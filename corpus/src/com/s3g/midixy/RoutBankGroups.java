package com.s3g.midixy;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

/** Immutable scene mix. Tag 0 passes directly to the shared mix. */
final class RoutBankGroups {
    static final int BANKS = GestureEngine.MIDI_BANKS;
    static final RoutBankGroups DIRECT = new RoutBankGroups(0, 100, 100, false, 50, 0);
    final int tags, one, two, cross, muteMask;
    final boolean enabled;
    private final float leftGain, rightGain;

    private RoutBankGroups(int tags, int one, int two, boolean enabled, int cross, int muteMask) {
        this.tags = tags;
        this.one = one;
        this.two = two;
        this.enabled = enabled;
        this.cross = cross;
        this.muteMask = muteMask;
        double angle = cross * Math.PI / 200;
        leftGain = muted(1) ? 0 : one * .01f * (!enabled ? 1 : cross == 100 ? 0 : (float)Math.cos(angle));
        rightGain = muted(2) ? 0 : two * .01f * (!enabled ? 1 : (float)Math.sin(angle));
    }

    int group(int bank) { return (tags >>> (2 * bank)) & 3; }
    /** With no assigned groups, each deck browses its four physical banks. */
    int nextBankForDeck(int deck, int current, int direction) {
        for (int step = 1; step <= BANKS; step++) {
            int bank = Math.floorMod(current + step * direction, BANKS);
            int member = tags == 0 ? bank / (BANKS / 2) + 1 : group(bank);
            if (member == deck + 1) return bank;
        }
        return -1;
    }

    float gain(int bank) {
        int group = group(bank);
        return group == 0 ? 1f : group == 1 ? leftGain : rightGain;
    }

    RoutBankGroups assign(int bank, int group) {
        int shift = 2 * bank;
        return new RoutBankGroups((tags & ~(3 << shift)) | (group << shift), one, two, enabled, cross, muteMask);
    }

    RoutBankGroups split() {
        int split = 0;
        for (int bank = 0; bank < BANKS; bank++) split |= (bank < BANKS / 2 ? 1 : 2) << (2 * bank);
        return new RoutBankGroups(split, one, two, enabled, cross, muteMask);
    }

    RoutBankGroups level(int group, int value) {
        return new RoutBankGroups(tags, group == 1 ? value : one, group == 2 ? value : two, enabled, cross, muteMask);
    }

    RoutBankGroups fade(boolean on, int position) { return new RoutBankGroups(tags, one, two, on, position, muteMask); }

    boolean muted(int group) { return (muteMask & (1 << (group - 1))) != 0; }

    RoutBankGroups mute(int group, boolean muted) {
        int bit = 1 << (group - 1);
        return new RoutBankGroups(tags, one, two, enabled, cross, muted ? muteMask | bit : muteMask & ~bit);
    }

    boolean same(RoutBankGroups next) {
        return next.muteMask == muteMask && next.tags == tags && next.one == one && next.two == two && next.cross == cross && next.enabled == enabled;
    }

    void write(DataOutputStream out, boolean withMutes) throws IOException {
        out.writeShort(tags);
        out.writeByte(one);
        out.writeByte(two);
        out.writeBoolean(enabled);
        out.writeByte(cross);
        if (withMutes) out.writeByte(muteMask);
    }

    static RoutBankGroups read(DataInputStream in, boolean withMutes) throws IOException {
        int tags = in.readUnsignedShort(), one = in.readUnsignedByte(), two = in.readUnsignedByte();
        int on = in.readUnsignedByte(), cross = in.readUnsignedByte();
        int mutes = withMutes ? in.readUnsignedByte() : 0;
        if (mutes > 3 || one > 100 || two > 100 || on > 1 || cross > 100) throw new IOException("Invalid bank group mix");
        RoutBankGroups state = new RoutBankGroups(tags, one, two, on == 1, cross, mutes);
        for (int bank = 0; bank < BANKS; bank++)
            if (state.group(bank) == 3) throw new IOException("Invalid bank group assignment");
        return state;
    }

    /** Five-ms ramps for bank meters/dry mix, group returns, and live changes of membership. */
    static final class Ramp {
        static final int DOMAINS = 3; // Direct, Group 1, Group 2
        private static final int MEMBERS = BANKS + 2;
        private static final int CHANNELS = MEMBERS + BANKS * DOMAINS;
        private final int length;
        private final float[] current = new float[CHANNELS], target = new float[CHANNELS], delta = new float[CHANNELS];
        private final int[] remaining = new int[CHANNELS];
        private final float[][] block = new float[CHANNELS][RoutPercussionMix.BLOCK];
        private final boolean[] moving = new boolean[CHANNELS];
        private final boolean[] reassigning = new boolean[BANKS];
        private RoutBankGroups previous;

        Ramp(int rate) {
            length = Math.max(1, rate / 200);
            Arrays.fill(current, 0, MEMBERS, 1f);
            Arrays.fill(target, 0, MEMBERS, 1f);
        }

        private void aim(int channel, float gain) {
            if (target[channel] == gain) return;
            target[channel] = gain;
            remaining[channel] = length;
            delta[channel] = (gain - current[channel]) / length;
        }

        private void membership(RoutBankGroups scene, int bank) {
            int assigned = scene.group(bank);
            for (int group = 0; group < DOMAINS; group++) {
                int ch = MEMBERS + DOMAINS * bank + group;
                float weight = group == assigned ? 1f : 0f;
                if (previous == null) current[ch] = target[ch] = weight;
                else aim(ch, weight);
            }
        }

        void begin(RoutBankGroups scene, int size) {
            if (scene != previous) {
                for (int bank = 0; bank < BANKS; bank++) {
                    aim(bank, scene.gain(bank));
                    if (previous == null || previous.group(bank) != scene.group(bank)) membership(scene, bank);
                }
                aim(BANKS, scene.leftGain);
                aim(BANKS + 1, scene.rightGain);
                previous = scene;
            }
            for (int ch = 0; ch < CHANNELS; ch++) {
                moving[ch] = remaining[ch] > 0;
                if (!moving[ch]) continue;
                for (int i = 0; i < size; i++) {
                    if (remaining[ch] > 0)
                        current[ch] = --remaining[ch] == 0 ? target[ch] : current[ch] + delta[ch];
                    block[ch][i] = current[ch];
                }
            }
            for (int bank = 0; bank < BANKS; bank++) {
                int ch = MEMBERS + bank * DOMAINS;
                reassigning[bank] = moving[ch] || moving[ch + 1] || moving[ch + 2];
            }
        }

        private float value(int ch, int offset) { return moving[ch] ? block[ch][offset] : current[ch]; }
        float at(int bank, int offset) { return bank < 0 ? 1f : value(bank, offset); }
        float groupGain(int group, int offset) { return group == 0 ? 1f : value(BANKS + group - 1, offset); }
        int group(int bank) { return bank < 0 ? 0 : previous.group(bank); }
        boolean reassigning(int bank) { return bank >= 0 && reassigning[bank]; }
        float membershipGain(int bank, int group, int offset) {
            return value(MEMBERS + DOMAINS * bank + group, offset);
        }
    }
}
