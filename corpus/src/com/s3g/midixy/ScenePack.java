package com.s3g.midixy;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** A pack holds named library entries only. The manifest is independent of project settings. */
final class ScenePack {
    static final long MAX_BYTES = 2L << 30;
    static final int MAX_ITEMS = 4096;
    final String app, name, id;
    private long unpackedBytes;
    final Map<String,String> scenes = new LinkedHashMap<>();
    final List<String> chains = new ArrayList<>();
    final Map<String,Long> media = new TreeMap<>();

    ScenePack(String app, String name, String id) throws IOException {
        this.app = app;
        this.name = RoutSceneLibrary.validateName(name);
        try { this.id = UUID.fromString(id).toString(); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid pack ID", invalid); }
    }

    String filename() {
        String cleaned = name.replaceAll("[^\\p{L}\\p{N} _.-]", "-").replaceFirst("^\\.+", "");
        return (cleaned.isEmpty() ? "Scenes" : cleaned) + RoutSceneLibrary.PACK_EXTENSION;
    }

    long unpackedBytes() { return unpackedBytes; }

    long audioBytes() { long bytes = 0; for (long size : media.values()) bytes += size; return bytes; }

    String summary() {
        String audio = media.isEmpty() ? "no sample files" : String.format(Locale.ROOT,
                audioBytes() < 1000000 ? "%.0f KB audio" : "%.1f MB audio",
                audioBytes() / (audioBytes() < 1000000 ? 1000.0 : 1000000.0));
        return scenes.size() + (scenes.size() == 1 ? " scene · " : " scenes · ")
                + chains.size() + (chains.size() == 1 ? " chain · " : " chains · ") + audio
                + String.format(Locale.ROOT, " · %.0f KB unpacked", unpackedBytes / 1024.0);
    }

    void writeManifest(ZipOutputStream zip) throws IOException {
        try {
            JSONObject json = new JSONObject();
            json.put("format", "s3g.scene-pack").put("version", 1).put("app", app).put("id", id).put("name", name);
            JSONArray rows = new JSONArray();
            for (Map.Entry<String,String> scene : scenes.entrySet()) {
                rows.put(new JSONObject().put("id", scene.getKey()).put("name", scene.getValue()));
            }
            json.put("scenes", rows).put("chains", new JSONArray(chains)).put("media", new JSONObject(media));
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(json.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (JSONException error) { throw new IOException("Cannot write pack manifest", error); }
    }

    static ScenePack inspect(File file, String app) throws IOException {
        try (ZipFile zip = new ZipFile(file)) { return inspect(zip, app); }
    }

    static ScenePack inspect(ZipFile zip, String app) throws IOException {
        try {
            if (zip.size() > MAX_ITEMS * 3 + 1) throw new IOException("Too many pack entries");
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            read(zip, "manifest.json", 4L << 20, in -> { copy(in, raw, 4L << 20); return null; });
            JSONObject json = new JSONObject(raw.toString("UTF-8"));
            if (!app.equals(json.getString("app")) || !"s3g.scene-pack".equals(json.getString("format"))
                    || json.getInt("version") != 1) throw new IOException("Choose a compatible " + app + " pack");
            ScenePack pack = new ScenePack(app, json.getString("name"), json.getString("id"));
            JSONArray scenes = json.getJSONArray("scenes"), chains = json.getJSONArray("chains");
            JSONObject media = json.getJSONObject("media");
            if (scenes.length() + chains.length() == 0 || scenes.length() + chains.length() > MAX_ITEMS
                    || media.length() > MAX_ITEMS) throw new IOException("Invalid pack counts");
            Set<String> expected = new HashSet<>();
            expected.add("manifest.json");
            for (int i = 0; i < scenes.length(); i++) {
                JSONObject scene = scenes.getJSONObject(i);
                String id = scene.getString("id");
                if (id.isEmpty() || id.length() > 120 || pack.scenes.put(id,
                        RoutSceneLibrary.validateName(scene.getString("name"))) != null)
                    throw new IOException("Invalid scene ID");
                expected.add(scenePath(i));
            }
            for (int i = 0; i < chains.length(); i++) {
                pack.chains.add(RoutSceneLibrary.validateName(chains.getString(i)));
                expected.add(chainPath(i));
            }
            long mediaBytes = 0;
            for (Iterator<String> keys = media.keys(); keys.hasNext();) {
                String key = keys.next();
                long size = media.getLong(key);
                if (!RoutSceneLibrary.validPackAsset(key, size) || size > MAX_BYTES - mediaBytes)
                    throw new IOException("Invalid pack audio entry");
                pack.media.put(key, size);
                mediaBytes += size;
                if ("SLAB".equals(app)) expected.add("media/" + key);
            }
            long total = 0;
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements();) {
                ZipEntry e = entries.nextElement();
                if (!expected.remove(e.getName()) || e.isDirectory() || e.getSize() < 0
                        || e.getSize() > MAX_BYTES - total) throw new IOException("Invalid pack contents");
                total += e.getSize();
            }
            if (!expected.isEmpty()) throw new IOException("Incomplete scene pack");
            pack.unpackedBytes = total;
            return pack;
        } catch (JSONException error) { throw new IOException("Invalid pack manifest", error); }
    }

    static String scenePath(int i) { return "scenes/" + i + ".bin"; }
    static String chainPath(int i) { return "chains/" + i + ".bin"; }

    interface Reader<T> { T read(DataInputStream in) throws IOException; }

    static <T> T read(ZipFile zip, String path, long limit, Reader<T> reader) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.getSize() < 0 || entry.getSize() > limit) throw new IOException("Invalid " + path);
        CRC32 crc = new CRC32();
        CheckedInputStream checked = new CheckedInputStream(zip.getInputStream(entry), crc);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FilterInputStream(checked) {
            private long remaining = entry.getSize();

            @Override public int read(byte[] bytes, int offset, int count) throws IOException {
                int n = super.read(bytes, offset, (int)Math.min(count, remaining + 1));
                if (n < 0 && remaining != 0 || n > remaining) throw new IOException("Invalid length for " + path);
                if (n > 0) remaining -= n;
                return n;
            }

            @Override public int read() throws IOException {
                int value = super.read();
                if (value == -1 ? remaining != 0 : remaining-- == 0) throw new IOException("Invalid length for " + path);
                return value;
            }
        }))) {
            T value = reader.read(in);
            if (in.read() != -1 || crc.getValue() != entry.getCrc()) throw new IOException("Damaged " + path);
            return value;
        }
    }

    static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] block = new byte[64 * 1024];
        long total = 0;
        for (int n; (n = in.read(block)) != -1;) {
            total += n;
            if (total > limit) throw new IOException("File exceeds pack size limit");
            out.write(block, 0, n);
        }
        return total;
    }

    static boolean identical(File a, File b) throws IOException {
        if (!a.isFile() || !b.isFile() || a.length() != b.length()) return false;
        try (DataInputStream left = new DataInputStream(new FileInputStream(a));
             DataInputStream right = new DataInputStream(new FileInputStream(b))) {
            byte[] x = new byte[65536], y = new byte[x.length];
            for (long leftBytes = a.length(); leftBytes > 0; leftBytes -= x.length) {
                int n = (int)Math.min(x.length, leftBytes);
                left.readFully(x, 0, n); right.readFully(y, 0, n);
                if (!Arrays.equals(x, y)) return false;
            }
        }
        return true;
    }

    static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        file.delete();
    }
}
