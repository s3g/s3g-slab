package com.s3g.midixy;

import android.media.midi.MidiDevice;
import android.media.midi.MidiDeviceInfo;
import android.media.midi.MidiManager;
import android.media.midi.MidiInputPort;
import android.media.midi.MidiOutputPort;
import android.media.midi.MidiReceiver;
import android.os.Bundle;
import android.os.Handler;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Receives CCs from Android MIDI sources. Device and port lifecycle run on the UI handler. */
final class RoutMidiInput {
    static final String AUTOMATIC = "", OFF = "off";
    private static final long RETRY_MS = 1200;

    interface Listener {
        void cc(String port, int source, int value);
        void disconnected(String port);
        void feedbackOpened();
    }

    /** Input and output labels use ROUT's direction. Port numbers are zero-based on Android. */
    static final class Endpoint {
        final MidiDeviceInfo device;
        final int number;
        final String key, label;

        Endpoint(MidiDeviceInfo device, int number, boolean incoming) {
            this.device = device;
            this.number = number;
            key = portKey(device, number);
            String name = deviceName(device);
            String port = "";
            int type = incoming ? MidiDeviceInfo.PortInfo.TYPE_OUTPUT : MidiDeviceInfo.PortInfo.TYPE_INPUT;
            for (MidiDeviceInfo.PortInfo info : device.getPorts()) {
                if (info.getType() == type && info.getPortNumber() == number) {
                    port = info.getName();
                    break;
                }
            }
            label = name + " · " + (port == null || port.trim().isEmpty()
                    ? "Port " + (number + 1) : port + " (" + (number + 1) + ")");
        }

        boolean peripheral() {
            Bundle properties = device.getProperties();
            return (properties.getString(MidiDeviceInfo.PROPERTY_NAME, "") + " "
                    + properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT, "")).contains("USB Peripheral Port");
        }

        boolean usb() { return peripheral() || device.getType() == MidiDeviceInfo.TYPE_USB; }
    }

    static List<Endpoint> endpoints(MidiDeviceInfo[] devices, boolean incoming) {
        ArrayList<Endpoint> result = new ArrayList<>();
        for (MidiDeviceInfo device : devices) {
            int count = incoming ? device.getOutputPortCount() : device.getInputPortCount();
            for (int i = 0; i < count; i++) result.add(new Endpoint(device, i, incoming));
        }
        return result;
    }

    static int matches(List<Endpoint> ports, String key) {
        int matches = 0;
        for (Endpoint port : ports) if (port.key.equals(key)) matches++;
        return matches;
    }

    static List<Endpoint> outputCandidates(List<Endpoint> ports, String key) {
        ArrayList<Endpoint> result = new ArrayList<>();
        if (OFF.equals(key) || !key.isEmpty() && matches(ports, key) != 1) return result;
        for (Endpoint port : ports) {
            if (key.isEmpty() ? port.usb() : port.key.equals(key)) result.add(port);
        }
        if (key.isEmpty()) result.sort((a, b) -> Boolean.compare(b.peripheral(), a.peripheral()));
        return result;
    }

    private final MidiManager manager;
    private final Handler handler;
    private final Listener listener;
    private final Map<Integer, Connection> connections = new HashMap<>();
    private final Runnable retry = this::refresh;
    private String selected = AUTOMATIC;
    private String surfaceKey = OFF;
    private boolean uniqueSurface;
    private MidiInputPort feedbackPort;
    private Connection surfaceOwner;
    private final byte[] ccBytes = new byte[3];
    private int expected, matches;

    void surface(String key) {
        if (key.equals(surfaceKey)) return;
        reset();
        surfaceKey = key;
        if (started) refresh();
    }

    boolean feedbackReady() { return feedbackPort != null; }

    boolean surfaceReceived() {
        for (Connection c : connections.values()) {
            for (Port p : c.ports) if (p != null && p.key.equals(surfaceKey)) return true;
        }
        return false;
    }

    boolean feedback(int deck, int cc, int value) {
        if (feedbackPort == null) return false;
        ccBytes[0] = (byte) (0xb0 + deck);
        ccBytes[1] = (byte) cc;
        ccBytes[2] = (byte) value;
        try {
            feedbackPort.send(ccBytes, 0, 3);
            return true;
        } catch (IOException | IllegalStateException unplugged) {
            closeFeedback(surfaceOwner);
            // Only the return port failed. Input and live loops still belong to this connection.
            scheduleRetry();
            return false;
        }
    }
    private boolean started;

    RoutMidiInput(MidiManager manager, Handler handler, Listener listener) {
        this.manager = manager;
        this.handler = handler;
        this.listener = listener;
    }

    void start() {
        started = true;
        refresh();
    }

    void select(String key) {
        if (selected.equals(key)) return;
        selected = key;
        reset();
        if (started) refresh();
    }

    void refresh() {
        if (!started) return;
        handler.removeCallbacks(retry);
        List<Endpoint> endpoints = endpoints(manager.getDevices(), true);
        uniqueSurface = !OFF.equals(surfaceKey) && matches(endpoints, surfaceKey) == 1;
        matches = selected.isEmpty() ? endpoints.size() : matches(endpoints, selected);
        expected = selected.isEmpty() ? endpoints.size() : matches == 1 ? 1 : 0;
        Map<Integer, MidiDeviceInfo> wanted = new HashMap<>();
        for (Endpoint port : endpoints) {
            if (accepts(port.key)) wanted.put(port.device.getId(), port.device);
        }
        for (int id : new ArrayList<>(connections.keySet())) {
            if (!wanted.containsKey(id)) remove(id);
        }
        for (MidiDeviceInfo device : wanted.values()) {
            Connection connection = connections.get(device.getId());
            if (connection == null) add(device);
            else if (connection.device != null) openPorts(device, connection);
        }
    }

    private boolean accepts(String key) {
        return uniqueSurface && key.equals(surfaceKey)
                || !key.equals(surfaceKey) && (selected.isEmpty() || matches == 1 && key.equals(selected));
    }

    private void add(MidiDeviceInfo info) {
        Connection connection = new Connection(info.getOutputPortCount());
        connections.put(info.getId(), connection);
        try {
            manager.openDevice(info, device -> finishOpen(info, connection, device), handler);
        } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
            finishOpen(info, connection, null);
        }
    }

    private void finishOpen(MidiDeviceInfo info, Connection connection, MidiDevice device) {
        if (connections.get(info.getId()) != connection) {
            close(device);
            return;
        }
        if (device == null) {
            connections.remove(info.getId());
            scheduleRetry();
            return;
        }
        connection.device = device;
        openPorts(info, connection);
    }

    private void closeFeedback(Connection owner) {
        if (owner != surfaceOwner) return;
        close(feedbackPort);
        feedbackPort = null;
        surfaceOwner = null;
    }

    private void openPorts(MidiDeviceInfo info, Connection connection) {
        for (int i = 0; i < connection.ports.length; i++) {
            String key = portKey(info, i);
            if (connection.ports[i] != null && !accepts(key)) {
                Port stale = connection.ports[i];
                stale.active = false;
                close(stale.output);
                connection.ports[i] = null;
                if (key.equals(surfaceKey)) closeFeedback(connection);
                listener.disconnected(key);
            }
            if (!accepts(key)) continue;
            if (connection.ports[i] == null) {
                MidiOutputPort port = null;
                try {
                    port = connection.device.openOutputPort(i);
                    if (port != null) {
                        Port receiver = new Port(key, port);
                        port.connect(receiver);
                        connection.ports[i] = receiver;
                    }
                } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
                    close(port);
                }
                if (connection.ports[i] == null) { scheduleRetry(); continue; }
            }
            if (!key.equals(surfaceKey) || feedbackPort != null || i >= info.getInputPortCount()) continue;
            try {
                feedbackPort = connection.device.openInputPort(i);
            } catch (IllegalArgumentException | IllegalStateException | SecurityException unavailable) {
                feedbackPort = null;
            }
            if (feedbackPort == null) scheduleRetry();
            else {
                surfaceOwner = connection;
                listener.feedbackOpened();
            }
        }
    }

    private void scheduleRetry() {
        handler.removeCallbacks(retry);
        if (started) handler.postDelayed(retry, RETRY_MS);
    }

    void remove(int id) {
        Connection connection = connections.remove(id);
        if (connection == null) return;
        closeFeedback(connection);
        for (Port port : connection.ports) {
            if (port == null) continue;
            port.active = false;
            close(port.output);
            listener.disconnected(port.key);
        }
        close(connection.device);
    }

    private void reset() {
        handler.removeCallbacks(retry);
        for (int id : new ArrayList<>(connections.keySet())) remove(id);
        expected = matches = 0;
    }

    void stop() {
        started = false;
        reset();
    }

    int connectedPorts() {
        int count = 0;
        for (Connection connection : connections.values()) {
            for (Port port : connection.ports) if (port != null && !port.key.equals(surfaceKey)) count++;
        }
        return count;
    }

    String status() {
        if (OFF.equals(selected)) return "Off";
        if (selected.equals(surfaceKey)) return "Assigned to DJ44";
        if (selected.isEmpty() && expected == 1 && surfaceReceived()) return "DJ44 on dedicated port";
        if (!selected.isEmpty() && matches > 1) return "Multiple matching ports";
        if (expected == 0) return selected.isEmpty() ? "No MIDI sources" : "Waiting for selected port";
        int connected = connectedPorts();
        if (connected == 0) return "Opening…";
        return connected + (connected == 1 ? " port connected" : " ports connected");
    }

    private static String deviceName(MidiDeviceInfo info) {
        Bundle properties = info.getProperties();
        return properties.getString(MidiDeviceInfo.PROPERTY_NAME,
                properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT, "MIDI"));
    }

    // This key is also saved in existing MIDI Learn mappings.
    private static String portKey(MidiDeviceInfo info, int index) {
        Bundle properties = info.getProperties();
        String name = deviceName(info);
        String identity = info.getType() + "/" + name
                + "/" + properties.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER, "")
                + "/" + properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT, "")
                + "/" + properties.getString(MidiDeviceInfo.PROPERTY_SERIAL_NUMBER, "") + "/" + index;
        UUID identifier = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
        return name.substring(0, Math.min(name.length(), 120)) + " / PORT " + (index + 1) + " / " + identifier;
    }

    private static void close(Closeable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException ignored) {
            // A disconnected device may already have closed its ports.
        }
    }

    private final class Port extends MidiReceiver {
        final String key;
        final MidiOutputPort output;
        final RoutModulation.CcDecoder decoder = new RoutModulation.CcDecoder();
        boolean active = true;

        Port(String key, MidiOutputPort output) {
            this.key = key;
            this.output = output;
        }

        @Override public void onSend(byte[] data, int offset, int count, long timestamp) {
            decoder.read(data, offset, count, (source, value) -> handler.post(() -> {
                if (active) listener.cc(key, source, value);
            }));
        }

        @Override public void onFlush() { decoder.reset(); }
    }

    private static final class Connection {
        final Port[] ports;
        MidiDevice device;

        Connection(int count) { ports = new Port[count]; }
    }
}
