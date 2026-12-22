package com.s3g.midixy;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

/** Parallel stereo returns and a shared priority sidechain for the PERC banks. */
final class RoutPercussionMix {
    enum Bus {
        DRUM("DRUM BUS", "DRUM",
                percent("RETURN", 65), percent("DRIVE", 35), percent("GLUE", 25), percent("TONE", 50),
                new Parameter("CIRCUIT", 0, "SOFT", "CLIP", "FOLD"), percent("SHAPE", 45),
                new Parameter("ROOM", -100, 100, 0), percent("WEIGHT", 45)),
        DUCK("PRIORITY DUCK", "DUCK KEY",
                percent("DEPTH", 55), new Parameter("THRESHOLD DB", -60, 0, -30),
                new Parameter("ATTACK MS", 1, 250, 4), new Parameter("HOLD MS", 0, 1000, 25),
                new Parameter("RELEASE MS", 10, 3000, 150), new Parameter("DETECTOR HPF HZ", 0, 2000, 0),
                new Parameter("KNEE DB", 0, 24, 0), new Parameter("ROUTE", 1, "DRY", "DRY + SENDS"), new Parameter("SCOPE", 0, "MIX", "GROUP")),
        DELAY("DELAY", "DELAY",
                percent("RETURN", 40), new Parameter("DIVISION", 2, "1/16", "1/8", "1/8 DOT", "1/4", "1/4 DOT", "1/32", "1/2"),
                new Parameter("FEEDBACK", 0, 88, 42), percent("TONE", 58), percent("CROSSFEED", 70)),
        REVERB("REVERB", "REVERB",
                percent("RETURN", 45), new Parameter("DECAY MS", 120, 8000, 1350),
                percent("TONE", 55), percent("WIDTH", 80),
                new Parameter("TYPE", 1, "PLATE", "ROOM"), new Parameter("PRE-DELAY MS", 0, 100, 0)),
        ROTARY("ROTARY", "ROTARY",
                new Parameter("CROSS PAN", -100, 100, -100), new Parameter("RATE", 0, 800, 80),
                percent("DEPTH", 70), percent("SPREAD", 100), new Parameter("RAMP MS", 50, 8000, 350),
                new Parameter("BALANCE", -100, 100, 0), new Parameter("CROSSOVER HZ", 250, 2000, 800), percent("MIX", 0)),
        TAPE("TAPE", "TAPE",
                new Parameter("FORMAT", 0, "2″", "1″", "½″", "¼″", "⅛″"), percent("REC LEVEL", 10),
                percent("AGE", 0), percent("CRINKLE", 0), percent("MECHANICS", 5),
                percent("INERTIA", 0), new Parameter("HISS", -84, -54, -72), percent("MIX", 0));

        private static Parameter percent(String label, int initial) {
            return new Parameter(label, 0, 100, initial);
        }

        boolean stereoInsert() { return this == ROTARY || this == TAPE; }

        final String label, shortLabel;
        final Parameter[] parameters;

        Bus(String label, String shortLabel, Parameter... parameters) {
            this.label = label;
            this.shortLabel = shortLabel;
            this.parameters = parameters;
        }
    }

    static final class Parameter {
        final String label;
        final int min, max, initial;
        final String[] choices;

        Parameter(String label, int min, int max, int initial) {
            this.label = label;
            this.min = min;
            this.max = max;
            this.initial = initial;
            this.choices = null;
        }

        Parameter(String label, int initial, String... choices) {
            this.label = label;
            this.min = 0;
            this.max = choices.length - 1;
            this.initial = initial;
            this.choices = choices;
        }
    }

    // Only these four have per-path sends in the existing mixer and scene format.
    static final Bus[] BUSES = {Bus.DRUM, Bus.DUCK, Bus.DELAY, Bus.REVERB};
    static final Bus[] ALL_EFFECTS = Bus.values();
    private static final float[] BEAT_MULTIPLIERS = {.25f, .5f, .75f, 1, 1.5f, .125f, 2};
    private static final int[] VERSION_15_FIELDS = {4, 5, 5, 4};



    static final int SCOPE = 8;

    static final class Settings {
        static final Settings DEFAULT = new Settings();
        private final int[][] values;

        private Settings() {
            values = new int[ALL_EFFECTS.length][];
            for (Bus bus : ALL_EFFECTS) {
                int[] row = new int[bus.parameters.length];
                for (int i = 0; i < row.length; i++) row[i] = bus.parameters[i].initial;
                values[bus.ordinal()] = row;
            }
        }

        private Settings(int[][] values) { this.values = values; }

        int value(Bus bus, int field) { return values[bus.ordinal()][field]; }

        Settings edit(Bus bus, int field, int value) {
            if (value(bus, field) == value) return this;
            int[][] next = values.clone();
            int index = bus.ordinal();
            next[index] = next[index].clone();
            next[index][field] = value;
            return new Settings(next);
        }

        boolean same(Settings other) {
            return this == other || Arrays.deepEquals(values, other.values);
        }

        boolean usesStereoInserts() {
            return !Arrays.equals(values[Bus.ROTARY.ordinal()], DEFAULT.values[Bus.ROTARY.ordinal()])
                    || !Arrays.equals(values[Bus.TAPE.ordinal()], DEFAULT.values[Bus.TAPE.ordinal()]);
        }

        boolean grouped(Bus bus) { return bus == Bus.DUCK && value(bus, SCOPE) != 0; }
        private static int count(Bus bus, boolean scoped) {
            return bus == Bus.DUCK && !scoped ? SCOPE : bus.parameters.length;
        }
        void write(DataOutputStream out, boolean includeInserts) throws IOException { write(out,includeInserts,false); }
        void write(DataOutputStream out, boolean includeInserts, boolean scoped) throws IOException {
            for (Bus bus : includeInserts ? ALL_EFFECTS : BUSES)
                for (int i=0; i<count(bus, scoped); i++) out.writeShort(value(bus,i));
        }

        static Settings read(DataInputStream in, boolean original, boolean includeInserts) throws IOException {
            return read(in,original,includeInserts,false);
        }
        static Settings read(DataInputStream in, boolean original, boolean includeInserts, boolean scoped) throws IOException {
            Settings settings = new Settings();
            for (Bus bus : includeInserts ? ALL_EFFECTS : BUSES) {
                int fields = original ? VERSION_15_FIELDS[bus.ordinal()] : count(bus, scoped);
                for (int i = 0; i < fields; i++) {
                    Parameter parameter = bus.parameters[i];
                    int value = in.readShort();
                    if (value < parameter.min || value > parameter.max) {
                        throw new IOException("Invalid percussion effect parameter");
                    }
                    settings.values[bus.ordinal()][i] = value;
                }
            }
            return settings;
        }
    }

    static final int BLOCK = 192;
    static final int DRUM = 0, DUCK = 1, DELAY = 2, REVERB = 3;

    // Mix lanes in these buffers are dry, drum, delay and reverb, respectively.
    private static final int DOMAINS = RoutBankGroups.Ramp.DOMAINS;
    private static final class Inputs {
        final float[][] priority = new float[4][BLOCK * 2], target = new float[4][BLOCK * 2];
        final float[] key = new float[BLOCK * 2];
        boolean used;
        void clear() {
            if (!used) return;
            for (int i = 0; i < 4; i++) {
                Arrays.fill(priority[i], 0);
                Arrays.fill(target[i], 0);
            }
            Arrays.fill(key, 0);
            used = false;
        }
        float signal(int lane, int sample, float reduction) {
            return priority[lane][sample] + target[lane][sample] * reduction;
        }
    }

    private final class DrumReturn {
        final RoutDrumBus processor;
        int tail;
        float left, right;
        DrumReturn(int rate) { processor = new RoutDrumBus(rate); }
        void process(float l, float r) {
            if (Math.abs(l) + Math.abs(r) > 1e-8f) tail = rate / 5;
            if (tail > 0) {
                tail--;
                processor.process(l, r);
                left = processor.left;
                right = processor.right;
            } else left = right = 0;
        }
        void reset() { tail = 0; left = right = 0; processor.resetHistory(); }
    }

    private final Inputs[] inputs = new Inputs[DOMAINS];
    private final DuckDetector sharedDuck = new DuckDetector();
    private final DuckDetector[] localDuck = new DuckDetector[DOMAINS];
    private final DrumReturn sharedDrum;
    private RoutBankGroups.Ramp groups;
    private int domains;
    private final float[] groupLevels = new float[DOMAINS];
    private final float[] mixed = new float[8]; // stereo pair for each of the four buses
    private final int rate;
    private final float slew, scopeStep;
    private final float[][] echo;
    private final float[] echoTone = new float[2];
    private final RoutReverb reverb;
    private final float[] returns = new float[3], returnTargets = new float[3];
    private Settings settings;
    private int bpm, echoHead, echoFrames, nextEchoFrames, oldEchoFrames, echoFade, echoValid;
    private int holdSamples, echoTail;
    private float duckThreshold, duckKnee, duckLower, duckDepth, duckAttack, duckRelease;
    private float hpf, sendDuck = 1, sendDuckTarget = 1;
    private float duckBlend, duckTarget;
    private float echoFeedback, echoCross, echoCoefficient;

    RoutPercussionMix(int rate) {
        this.rate = rate;
        slew = 200f / rate;
        scopeStep = 1f / Math.max(1, rate / 100); // 10 ms to change routing during playback
        echo = new float[2][3 * rate + 1];
        sharedDrum = new DrumReturn(rate);
        for (int i = 0; i < DOMAINS; i++) {
            inputs[i] = new Inputs();
            localDuck[i] = new DuckDetector();
        }
        reverb = new RoutReverb(rate);
        configure(Settings.DEFAULT, RoutPercussion.DEFAULT_BPM);
        System.arraycopy(returnTargets, 0, returns, 0, returns.length);
    }

    void configure(Settings next, int tempo) {
        if (settings == next && bpm == tempo) return;
        bpm = tempo;
        updateDelayTime(tempo, next.value(Bus.DELAY, 1));
        if (settings == next) return;
        settings = next;
        returnTargets[0] = next.value(Bus.DRUM, 0) * .01f;
        returnTargets[1] = next.value(Bus.DELAY, 0) * .01f;
        returnTargets[2] = next.value(Bus.REVERB, 0) * .01f;
        configureDrum(sharedDrum, next);
        float nextDuck = next.grouped(Bus.DUCK) ? 1 : 0;
        // Discard dormant histories when a previously inaudible processor comes online.
        if (nextDuck != duckTarget) {
            if (duckBlend == 0) for (DuckDetector detector : localDuck) detector.reset();
            if (duckBlend == 1) sharedDuck.reset();
        }
        duckTarget = nextDuck;
        duckDepth = next.value(Bus.DUCK, 0) * .01f;
        duckThreshold = (float) Math.pow(10, next.value(Bus.DUCK, 1) / 20d);
        duckKnee = next.value(Bus.DUCK, 6);
        duckLower = duckThreshold * (float) Math.pow(10, -duckKnee / 40);
        duckAttack = timeCoefficient(next.value(Bus.DUCK, 2));
        holdSamples = next.value(Bus.DUCK, 3) * rate / 1000;
        duckRelease = timeCoefficient(next.value(Bus.DUCK, 4));
        int frequency = next.value(Bus.DUCK, 5);
        hpf = frequency == 0 ? 0 : (float) Math.exp(-2 * Math.PI * frequency / rate);
        sendDuckTarget = next.value(Bus.DUCK, 7);
        echoFeedback = next.value(Bus.DELAY, 2) * .01f;
        echoCross = next.value(Bus.DELAY, 4) * .01f;
        echoCoefficient = .025f + .48f * next.value(Bus.DELAY, 3) * .01f;
        reverb.configure(next.value(Bus.REVERB, 4), next.value(Bus.REVERB, 1), next.value(Bus.REVERB, 5),
                next.value(Bus.REVERB, 2), next.value(Bus.REVERB, 3));
    }

    private void configureDrum(DrumReturn drum, Settings next) {
        drum.processor.configure(next.value(Bus.DRUM, 4), next.value(Bus.DRUM, 1), next.value(Bus.DRUM, 2),
                next.value(Bus.DRUM, 6), next.value(Bus.DRUM, 7), next.value(Bus.DRUM, 3), next.value(Bus.DRUM, 5));
    }

    private void updateDelayTime(int tempo, int division) {
        nextEchoFrames = Math.min(echo[0].length - 1,
                Math.round(60f / tempo * rate * BEAT_MULTIPLIERS[division]));
        if (echoTail == 0) {
            echoFrames = nextEchoFrames;
            echoFade = 0;
        }
    }

    private float timeCoefficient(int ms) {
        return (float) (1 - Math.exp(-1000d / (ms * rate)));
    }

    boolean ringing() {
        if (echoTail > 0 || reverb.ringing() || duckBlend != duckTarget
                || sharedDrum.tail > 0 || duckBlend < 1 && sharedDuck.ringing()) return true;
        for (int i = 0; i < DOMAINS; i++) {
            if (duckBlend > 0 && localDuck[i].ringing()) return true;
        }
        return false;
    }

    void begin(int frames) { begin(frames, null); }

    void begin(int frames, RoutBankGroups.Ramp groups) {
        this.groups = groups;
        domains = duckBlend == 0 && duckTarget == 0 ? 1 : DOMAINS;
        for (Inputs bus : inputs) bus.clear();
    }

    static boolean isPriority(float key) { return key > .001f; }

    void add(int bank, int frame, float left, float right, float[] sends) {
        float key = sends[DUCK];
        addFeeds(bank, frame, isPriority(key), left, right, key * left, key * right,
                sends[DRUM] * left, sends[DRUM] * right, sends[DELAY] * left, sends[DELAY] * right,
                sends[REVERB] * left, sends[REVERB] * right);
    }

    void addFeeds(int bank, int frame, boolean priority, float left, float right, float keyL, float keyR,
                  float drumL, float drumR, float delayL, float delayR, float reverbL, float reverbR) {
        if (domains == 1 || groups == null) {
            float gain = groups == null ? 1f : groups.at(bank, frame);
            feed(inputs[0], frame, gain, priority, left, right, keyL, keyR, drumL, drumR, delayL, delayR, reverbL, reverbR);
        } else if (groups.reassigning(bank)) {
            for (int group = 0; group < DOMAINS; group++) {
                float gain = groups.membershipGain(bank, group, frame);
                if (gain > 0) feed(inputs[group], frame, gain, priority, left, right, keyL, keyR,
                        drumL, drumR, delayL, delayR, reverbL, reverbR);
            }
        } else {
            feed(inputs[groups.group(bank)], frame, 1, priority, left, right, keyL, keyR,
                    drumL, drumR, delayL, delayR, reverbL, reverbR);
        }
    }

    private static void feed(Inputs in, int frame, float weight, boolean priority, float left, float right,
                             float keyL, float keyR, float drumL, float drumR,
                             float delayL, float delayR, float reverbL, float reverbR) {
        in.used = true;
        int sample = 2 * frame;
        float[][] mix = priority ? in.priority : in.target;
        if (priority) sum(in.key, sample, keyL, keyR, weight);
        sum(mix[0], sample, left, right, weight);
        sum(mix[1], sample, drumL, drumR, weight);
        sum(mix[2], sample, delayL, delayR, weight);
        sum(mix[3], sample, reverbL, reverbR, weight);
    }

    private static void sum(float[] bus, int sample, float left, float right, float gain) {
        bus[sample] += left * gain;
        bus[sample + 1] += right * gain;
    }

    void render(float[] stereo, int start, int frames) {
        for (int frame = 0; frame < frames; frame++) {
            int output = 2 * (start + frame);
            mixFrame(frame);
            for (int i = 0; i < returns.length; i++) returns[i] += slew * (returnTargets[i] - returns[i]);

            float echoL = mixed[4], echoR = mixed[5];
            if (Math.abs(echoL) + Math.abs(echoR) > 1e-9f) echoTail = 50 * rate;
            float delayedL = 0, delayedR = 0;
            if (echoTail > 0) {
                echoTail--;
                if (echoFade == 0 && echoFrames != nextEchoFrames) {
                    oldEchoFrames = echoFrames;
                    echoFrames = nextEchoFrames;
                    echoFade = rate / 50;
                }
                delayedL = tap(0);
                delayedR = tap(1);
                echo[0][echoHead] = echoL + echoFeedback * (echoTone[0] * (1 - echoCross) + echoTone[1] * echoCross);
                echo[1][echoHead] = echoR + echoFeedback * (echoTone[1] * (1 - echoCross) + echoTone[0] * echoCross);
                if (++echoHead == echo[0].length) echoHead = 0;
                if (echoValid < echo[0].length - 1) echoValid++;
                if (echoFade > 0) echoFade--;
                if (echoTail == 0) {
                    echoValid = 0;
                    Arrays.fill(echoTone, 0);
                }
            }
            reverb.process(mixed[6], mixed[7]);
            stereo[output] = mixed[0] + sharedDrum.left * returns[0] + delayedL * returns[1] + reverb.left * returns[2];
            stereo[output + 1] = mixed[1] + sharedDrum.right * returns[0] + delayedR * returns[1] + reverb.right * returns[2];
        }
    }

    private float approach(float now, float target) {
        return now < target ? Math.min(target, now + scopeStep) : Math.max(target, now - scopeStep);
    }

    private void mixFrame(int frame) {
        int sample = frame * 2;
        duckBlend = approach(duckBlend, duckTarget);
        sendDuck += (sendDuckTarget - sendDuck) * slew;
        if (domains == 1) {
            Inputs in = inputs[0];
            sharedDuck.process(in.key[sample], in.key[sample + 1]);
            float sendGain = 1 - sendDuck * (1 - sharedDuck.gain);
            for (int bus = 0; bus < 4; bus++) {
                float gain = bus == 0 ? sharedDuck.gain : sendGain;
                mixed[2 * bus] = in.signal(bus, sample, gain);
                mixed[2 * bus + 1] = in.signal(bus, sample + 1, gain);
            }
            sharedDrum.process(mixed[2], mixed[3]);
            return;
        }
        float keyL = 0, keyR = 0;
        for (int i = 0; i < domains; i++) {
            float level = groups == null ? 1 : groups.groupGain(i, frame);
            groupLevels[i] = level;
            if (duckBlend < 1 && inputs[i].used) {
                keyL += level * inputs[i].key[sample];
                keyR += level * inputs[i].key[sample + 1];
            }
        }
        if (duckBlend < 1) sharedDuck.process(keyL, keyR);
        Arrays.fill(mixed, 0);
        for (int i = 0; i < domains; i++) {
            Inputs in = inputs[i];
            if (duckBlend > 0 && (in.used || localDuck[i].ringing()))
                localDuck[i].process(in.key[sample], in.key[sample + 1]);
            float level = groupLevels[i];
            if (in.used) {
                float dryGain = sharedDuck.gain + duckBlend * (localDuck[i].gain - sharedDuck.gain);
                float sendGain = 1 - sendDuck * (1 - dryGain);
                for (int bus = 0; bus < 4; bus++) {
                    float reduction = bus == 0 ? dryGain : sendGain;
                    float l = in.signal(bus, sample, reduction), r = in.signal(bus, sample + 1, reduction);
                    mixed[2 * bus] += l * level;
                    mixed[2 * bus + 1] += r * level;
                }
            }

        }
        sharedDrum.process(mixed[2], mixed[3]);
    }

    private final class DuckDetector {
        final float[] previous = new float[2], filtered = new float[2];
        float gain = 1;
        int hold;
        boolean ringing() { return gain < .9999f || hold > 0; }
        void reset() { gain = 1; hold = 0; Arrays.fill(previous, 0); Arrays.fill(filtered, 0); }

        void process(float left, float right) {
            float key = Math.max(Math.abs(filter(0, left)), Math.abs(filter(1, right)));
            float target = 1;
            if (duckDepth > 0 && key > duckLower) {
                float over = 20 * (float) Math.log10(key / duckThreshold);
                float inside = over + .5f * duckKnee;
                float excess = duckKnee == 0 || over >= .5f * duckKnee ? Math.max(0, over)
                        : inside * inside / (2 * duckKnee);
                target = Math.max(1 - duckDepth, (float) Math.pow(10, -.0375f * excess));
            }
            if (target < gain) {
                hold = holdSamples;
                gain += (target - gain) * duckAttack;
            } else if (hold > 0) hold--;
            else gain += (target - gain) * duckRelease;
        }

        float filter(int side, float input) {
            float value = hpf * (filtered[side] + input - previous[side]);
            previous[side] = input;
            filtered[side] = value;
            return hpf == 0 ? input : value;
        }
    }

    private float tap(int side) {
        float[] line = echo[side];
        float value = echoFrames > echoValid ? 0 : line[(echoHead - echoFrames + line.length) % line.length];
        if (echoFade > 0) {
            float old = oldEchoFrames > echoValid ? 0 : line[(echoHead - oldEchoFrames + line.length) % line.length];
            value += (old - value) * echoFade / (rate / 50f);
        }
        echoTone[side] += echoCoefficient * (value - echoTone[side]);
        return echoTone[side];
    }
}
