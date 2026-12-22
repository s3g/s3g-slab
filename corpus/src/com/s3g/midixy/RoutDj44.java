package com.s3g.midixy;

import java.util.Arrays;

/** Faderfox DJ44, decks A/B, FX 1/2 and momentary CC keys. UI-thread owned. */
final class RoutDj44 {
    interface Host {
        RoutBankGroups groups();
        void mix(int target, int percent);
        int mainLevel();
        void setMainLevel(int percent);
        void toggleStripMute(int bank, int strip);
        void stripChanged(int bank, int strip, String control, int value);
        void pathsChanged();
        boolean launchClip(int bank,int slot,long now);
        void recordClipMix(int bank,boolean synth,int strip,int control,int previous,int value);
        void deckFocusChanged();
        FollowPage openStripPage();
        void follow(FollowPage page, int bank, int strip, String control, int pickupPercent);
        void scenes(int direction); // zero loads the selected scene
        boolean feedback(int deck, int cc, int value);
    }

    enum FollowPage { MIX, EQ, SENDS, BANKS, GROUPS }

    private enum StripControl {
        LEVEL, PAN, DELAY, REVERB, HIGH, MID, LOW, MID_FREQ, DRUM, DUCK, ENSEMBLE;

        int range() {
            switch (this) {
                case HIGH: case MID: case LOW: return 2 * RoutMixerEq.MAX_GAIN;
                case MID_FREQ: return RoutMixerEq.MID_STEPS - 1;
                case PAN: return 200;
                default: return 100;
            }
        }
    }
    private static final int STRIP_CONTROLS = StripControl.values().length;
    // Physical order by CC: Gain, High, Mid, Low, Pan, Filter.
    private static final StripControl[] MIX = {StripControl.LEVEL, StripControl.HIGH, StripControl.MID,
            StripControl.LOW, StripControl.PAN, StripControl.MID_FREQ};
    private static final StripControl[] SEND_PERC = {StripControl.LEVEL, StripControl.DELAY, StripControl.REVERB,
            StripControl.DRUM, StripControl.PAN, StripControl.DUCK};
    private static final StripControl[] SEND_SYNTH = {StripControl.LEVEL, StripControl.DELAY, StripControl.REVERB,
            StripControl.ENSEMBLE, StripControl.PAN, StripControl.DUCK};
    private static final int FX_ASSIGN_LEFT = 40, FX_ASSIGN_RIGHT = 42, FILTER_KEY = 50, CUP = 76;
    // DJ44 uses separate feedback registers for bar modes 1–5 and fader modes 6–7.
    private static final int LEVEL_BAR = 88, FADER = 22;
    private static final int BANKS = GestureEngine.MIDI_BANKS, PATHS = GestureEngine.LANES;
    private final GestureEngine[] banks;
    private final Host host;
    private final GestureEngine.GroupLoop[] loops;
    private final boolean[] midiLoop = new boolean[2];
    void touchMarked(int group) { midiLoop[group] = false; }

    private final int[] focus = {0, 4};
    private final int[][] paths = new int[2][BANKS];
    private final int[][] strips = new int[2][BANKS];
    private final boolean[] sends = new boolean[2];
    private final long[] stripUntil = new long[2], bankUntil = new long[2];
    private int focusState = -1;
    private final int[] physical = new int[256], written = new int[256], targets = new int[256];
    // Momentary keys normally send a release. A lost release must not swallow the next performance gesture.
    private static final int DUPLICATE_DOWN_MS = 180;
    private final long[] downUntil = new long[256];
    private final int[] sent = new int[256];
    private boolean shift;
    boolean followOnThor;

    private void follow(FollowPage page, int bank, int strip, String control) {
        if (followOnThor) host.follow(page, bank, strip, control, pickupAt);
    }

    private void followStripSelection(int deck) {
        int bank = focus[deck];
        follow(sends[deck] ? FollowPage.SENDS : FollowPage.MIX, bank, strips[deck][bank],
                sends[deck] ? "DELAY" : "LEVEL");
    }
    private boolean percentDisplay = true, bankPercentDisplay = true;
    private int lastSource = -1, lastValue, pickupAt = -1;
    private final GestureEngine[] scrubBank = new GestureEngine[2];
    private final GestureEngine.Lane[] scrubLane = new GestureEngine.Lane[2];
    private static final int LCD_HOLD_MS = 1500;
    private static final int INDICATOR_REFRESH_MS = 2000;
    private long nextDisplayRefresh, displayTestUntil;
    private final long[] sizeUntil = new long[2];
    private final long[] scrubUntil = new long[2];

    RoutDj44(GestureEngine[] banks, Host host) {
        this(banks, host, new GestureEngine.GroupLoop[] {
                new GestureEngine.GroupLoop(banks, 1), new GestureEngine.GroupLoop(banks, 2)
        });
    }

    RoutDj44(GestureEngine[] banks, Host host, GestureEngine.GroupLoop[] groupLoops) {
        this.banks = banks;
        this.host = host;
        this.loops = groupLoops;
        invalidateFeedback();
        resetPickup();
    }

    void disconnect(long now) {
        endScrubs(now);
        for (int d = 0; d < loops.length; d++) {
            if (midiLoop[d]) loops[d].clear(now);
            midiLoop[d] = false;
        }
        Arrays.fill(sizeUntil, 0);
        Arrays.fill(stripUntil, 0);
        Arrays.fill(bankUntil, 0);
        Arrays.fill(downUntil, 0);
        nextDisplayRefresh = displayTestUntil = 0;
        shift = false;
        lastSource = pickupAt = -1;
        invalidateFeedback();
        resetPickup();
    }

    void endScrubs(long now) {
        for (int deck = 0; deck < 2; deck++) endScrub(deck, now);
    }

    private void endScrub(int deck, long now) {
        GestureEngine.Lane lane = scrubLane[deck];
        if (lane != null && lane.scrubPointer == 128 + deck) scrubBank[deck].endScrub(lane, now);
        scrubLane[deck] = null;
        scrubBank[deck] = null;
    }

    void groupAssignmentsChanged(RoutBankGroups groups, long now) {
        for (GestureEngine.GroupLoop loop : loops) loop.releaseUnassigned(groups, now);
    }

    void tick(long now) {
        if (now >= displayTestUntil) displayTestUntil = 0;
        if (now >= nextDisplayRefresh) {
            // The device can overwrite indicators after a successful send.
            for (int deck = 0; deck < 2; deck++) invalidateDisplay(deck);
            invalidateGroupBars();
            nextDisplayRefresh = now + INDICATOR_REFRESH_MS;
        }
        int state = bankMode(0) * 3 + bankMode(1);
        if (selectedStripMuted(0)) state |= 16;
        if (selectedStripMuted(1)) state |= 32;
        if (state != focusState) {
            focusState = state;
            host.deckFocusChanged();
        }
        for (int deck = 0; deck < 2; deck++) {
            if (now >= bankUntil[deck]) bankUntil[deck] = 0;
            if (now >= stripUntil[deck]) stripUntil[deck] = 0;
            if (now >= sizeUntil[deck]) sizeUntil[deck] = 0;
            if (scrubLane[deck] != null && now >= scrubUntil[deck]) {
                endScrub(deck, now);
                host.pathsChanged();
            }
        }
    }

    void invalidateFeedback() { Arrays.fill(sent, -1); }

    boolean percentDisplay() { return percentDisplay; }

    boolean bankPercentDisplay() { return bankPercentDisplay; }

    void setDisplayScales(boolean pathPercent, boolean bankPercent) {
        percentDisplay = pathPercent;
        bankPercentDisplay = bankPercent;
        invalidateFeedback();
    }

    private static int displayValue(int number, boolean percentDisplay) {
        // Scale 1 bins 128 incoming values into 100 digits. Scale 9 takes the digit directly.
        return percentDisplay ? (number * 128 + 99) / 100 : number;
    }

    private int selectedPath(int deck) { return paths[deck][focus[deck]]; }

    private int bankMode(int deck) {
        GestureEngine bank = banks[focus[deck]];
        return bank.synthMode() ? 2 : bank.percussionMode() ? 1 : 0;
    }

    private boolean selectedStripMuted(int deck) {
        int bank = focus[deck];
        return banks[bank].stripMuted(strips[deck][bank]);
    }

    String focusLabel(int deck) {
        int bank = focus[deck], mode = bankMode(deck), strip = strips[deck][bank] + 1;
        String sound = mode == 0 ? "CC" : (mode == 2 ? "P" : "N") + strip + (sends[deck] ? " SENDS" : " MIX");
        return RoutPercussion.bankName(bank) + ":" + sound + (selectedStripMuted(deck) ? " MUTE" : "") + " · " + RoutPercussion.pathName(selectedPath(deck));
    }

    String deckMark(int bank, int path) { return mark(paths, bank, path); }
    String stripMark(int bank, int strip) { return mark(strips, bank, strip); }

    private String mark(int[][] selected, int bank, int slot) {
        boolean left = focus[0] == bank && selected[0][bank] == slot;
        boolean right = focus[1] == bank && selected[1][bank] == slot;
        if (left && right) return "L/R";
        return left ? "L" : right ? "R" : "";
    }

    private void rearmStrip(int deck) {
        for (int cc = 10; cc <= 20; cc += 2) targets[deck * 128 + cc] = -1;
    }

    private void moveStrip(int deck, int delta, long now) {
        int bank = focus[deck];
        strips[deck][bank] = Math.floorMod(strips[deck][bank] + delta, PATHS);
        rearmStrip(deck);
        bankUntil[deck] = 0;
        stripUntil[deck] = now + LCD_HOLD_MS;
        sizeUntil[deck] = 0;
        host.deckFocusChanged();
        followStripSelection(deck);
    }

    private void toggleSends(int deck) {
        sends[deck] = !sends[deck];
        rearmStrip(deck);
        host.deckFocusChanged();
        followStripSelection(deck);
    }

    private void resetPickup() {
        Arrays.fill(physical, -1);
        Arrays.fill(written, -1);
        Arrays.fill(targets, -1);
    }

    void resetSceneControls() {
        Arrays.fill(sizeUntil, 0);
        Arrays.fill(stripUntil, 0);
        Arrays.fill(bankUntil, 0);
        resetPickup();
    }

    // Arm on crossing the software value. Re-arm after another editor or a routing change.
    private boolean pickup(int source, int target, int current, int value) {
        int previous = targets[source] == target ? physical[source] : -1;
        boolean caught = previous >= 0 && written[source] == current;
        if (!caught) caught = Math.abs(value - current) <= 1
                || previous >= 0 && (previous - current) * (value - current) <= 0;
        physical[source] = value;
        targets[source] = target;
        written[source] = caught ? value : -1;
        if (!caught) pickupAt = current;
        return caught;
    }

    private boolean press(int source, int value, long now) {
        source &= ~1; // A release can arrive on the shifted address.
        boolean pressed = value != 0 && now >= downUntil[source];
        downUntil[source] = value == 0 ? 0 : now + DUPLICATE_DOWN_MS;
        return pressed;
    }

    private static int percent(int midi) { return Math.round(100 * midi / 127f); }
    private static int midi(int percent) { return Math.round(127 * percent / 100f); }
    private static int relative(int value) { return value < 64 ? value : value - 128; }

    String inputReadout() {
        if (lastSource < 0) return "Move a DJ44 control";
        int channel = (lastSource >> 7) + 1, cc = lastSource & 127;
        String event = "CH " + channel + "  CC " + cc + "  " + lastValue;
        if (channel > 2) return event + "\nOutside preset channels";
        if (pickupAt >= 0) return event + "\nPick up at " + pickupAt + "%";
        if (cc == 92) return event + "\nCrossfade " + host.groups().cross + "%";
        return event;
    }

    void cc(int source, int value, long now) {
        lastSource = source;
        lastValue = value;
        pickupAt = -1;
        int deck = source >> 7, cc = source & 127;
        if (deck == 2 && cc >= 92 && cc <= 99) {
            // A hardware bar-mode announcement can arrive between mix edits.
            invalidateGroupBars();
            return;
        }
        if (deck > 1) return;
        // The DJ44 global section selects either channel independently of its two decks.
        if (cc == 116) {
            boolean held = value != 0;
            if (held == shift) return;
            shift = held;
            for (int d = 0; d < 2; d++) {
                if (held) {
                    stripUntil[d] = 0;
                    bankUntil[d] = 0;
                } else if (bankUntil[d] != 0) {
                    bankUntil[d] = now + LCD_HOLD_MS;
                }
                invalidateDisplay(d);
                refreshDisplay(d);
            }
            if (displayTestUntil != 0) refreshGroupBars();
            return;
        }
        if (cc == 94) {
            int next = percent(value), current = host.mainLevel();
            if (pickup(source, 94, current, next) && next != current) host.setMainLevel(next);
            return;
        }
        if (cc == 102) {
            int step = relative(value);
            if (step != 0) host.scenes(step);
            return;
        }
        if (cc == 108 || cc == 110) {
            if (press(source, value, now)) host.scenes(0);
            return;
        }
        if (value == 0 && cc >= 30 && cc <= 87 && cc % 2 != 0) {
            press(source, value, now);
            return;
        }
        RoutBankGroups groups = host.groups();
        if (cc == 48) {
            if (!press(source, value, now)) return;
            loops[deck].rewindGroup(groups, now);
            host.pathsChanged();
            return;
        }
        if (cc == 52) {
            if (press(source, value, now)) {
                host.mix(RoutModulation.GROUP_MUTE_1 + deck, groups.muted(deck + 1) ? 0 : 100);
                follow(FollowPage.GROUPS, -1, deck * 4, "MUTE");
            }
            return;
        }
        if (cc == FADER || cc == 92) {
            int target = cc == 92 ? RoutModulation.CROSSFADE : RoutModulation.GROUP_1 + deck;
            int current = cc == 92 ? groups.cross : deck == 0 ? groups.one : groups.two;
            if (pickup(source, target, current, percent(value))) host.mix(target, percent(value));
            follow(FollowPage.GROUPS, -1, cc == 92 ? 0 : deck * 4, cc == 92 ? "CROSSFADE" : "LEVEL");
            return;
        }
        if (cc % 2 == 0 && (cc >= 2 && cc <= 8 || cc >= 30 && cc <= 36)) {
            boolean mute = cc >= 30;
            int index = deck * 4 + (cc - (mute ? 30 : 2)) / 2;
            GestureEngine fixed = banks[index];
            if (mute) {
                if (press(source, value, now) && fixed.noteMode()) {
                    host.mix(RoutModulation.BANK_MUTE + index, fixed.bankMuted ? 0 : 100);
                    follow(FollowPage.BANKS, -1, index, "MUTE");
                }
            } else if (fixed.noteMode()) {
                int target = RoutModulation.MIX_BASE + index;
                int current = fixed.synthMode() ? fixed.synth.bankLevel : fixed.percussion.bankLevel;
                if (pickup(source, target, current, percent(value))) host.mix(target, percent(value));
                follow(FollowPage.BANKS, -1, index, "LEVEL");
            }
            return;
        }

        int b = focus[deck], p = paths[deck][b];
        GestureEngine bank = banks[b];
        if (cc == FX_ASSIGN_LEFT || cc == FX_ASSIGN_RIGHT || cc == CUP) {
            if (press(source, value, now) && bank.noteMode()) {
                if (cc == CUP) {
                    host.toggleStripMute(b, strips[deck][b]);
                    follow(FollowPage.MIX, b, strips[deck][b], "MUTE");
                } else moveStrip(deck, cc == FX_ASSIGN_LEFT ? -1 : 1, now);
            }
            return;
        }
        // Shift + Seek can arrive on its shifted address or on its base CC with Shift down.
        if (cc == 25 || cc == 24 && shift) {
            int delta = relative(value);
            if (delta != 0 && bank.noteMode()) {
                endScrub(deck, now);
                moveStrip(deck, delta, now);
            }
            return;
        }
        if (cc == FILTER_KEY || cc == 83 || cc == 82 && shift) {
            if (press(source, value, now) && bank.noteMode()) toggleSends(deck);
            return;
        }
        if (cc == 78 || cc == 80 || cc == 79 || cc == 81) {
            if (!press(source, value, now)) return;
            int delta = cc < 80 ? -1 : 1;
            if (cc % 2 != 0 || shift) {
                int next = groups.nextBankForDeck(deck, b, delta);
                if (next >= 0) selectBank(deck, next, now);
            } else {
                endScrub(deck, now);
                sizeUntil[deck] = 0;
                stripUntil[deck] = 0;
                bankUntil[deck] = 0;
                paths[deck][b] = Math.floorMod(p + delta, PATHS);
                host.deckFocusChanged();
            }
            return;
        }
        if (cc >= 58 && cc <= 65) {
            if (!press(source, value, now)) return;
            int slot = (cc - 58) / 2;
            if (cc % 2 != 0 || shift) {
                selectBank(deck, deck * 4 + slot, now);
            }
            else if (host.launchClip(b, slot, now)) {
                host.pathsChanged();
            }
            return;
        }
        if (cc >= 10 && cc <= 20 && cc % 2 == 0) {
            if (bank.noteMode()) {
                StripControl[] page = sends[deck] ? (bank.synthMode() ? SEND_SYNTH : SEND_PERC) : MIX;
                StripControl control = page[(cc - 10) / 2];
                strip(source, b, strips[deck][b], control, percent(value), now);
            }
            return;
        }
        GestureEngine.Lane lane = bank.lanes[p];
        // Loop keys have no secondary action. Accept either hardware layer, including across a Shift release.
        if (cc == 45 || cc == 47 || cc == 85) cc--;
        switch (cc) {
            case 26: case 44: case 46: case 84:
                if (cc != 26 && !press(source, value, now)) return;
                bankUntil[deck] = 0;
                stripUntil[deck] = 0;
                GestureEngine.GroupLoop loop = loops[deck];
                if (cc == 44) {
                    if (!loop.markIn(groups, now)) return;
                    midiLoop[deck] = true;
                }
                else if (cc == 46) loop.markOut(now);
                else if (cc == 84) loop.restart(now);
                else if (relative(value) != 0) loop.resize(relative(value), now);
                else return;
                if (loop.size.length > 0 && (cc == 26 || loop.active())) {
                    sizeUntil[deck] = now + LCD_HOLD_MS;
                    // The hardware can also write its own encoder display between feedback frames.
                    sent[deck * 128 + 26] = -1;
                } else sizeUntil[deck] = 0;
                break;
            case 56: case 74: case 82:
                if (!press(source, value, now)) return;
                bankUntil[deck] = 0;
                endScrub(deck, now);
                if (lane.duration == 0 || lane.pointer >= 0 || lane.scrubPointer >= 0) return;
                if (cc == 56) bank.toggle(lane, now);
                else bank.rewind(lane, now);
                break;
            case 28: case 24:
                int delta = relative(value);
                if (delta == 0 || lane.pointer >= 0 || lane.duration == 0) return;
                if (lane.scrubPointer >= 0 && (lane != scrubLane[deck] || lane.scrubPointer != 128 + deck)) return;
                if (cc == 28) {
                    float speed = (float) (lane.speed * Math.pow(2, delta / 48.0));
                    bank.setTransport(lane, speed, lane.direction, lane.retrigger, now);
                } else if (lane.scrubPointer == 128 + deck || bank.beginScrub(lane, 128 + deck, now)) {
                    scrubBank[deck] = bank;
                    scrubLane[deck] = lane;
                    scrubUntil[deck] = now + 110;
                    float fraction = (lane.scrubPosition - lane.travelStart()) / lane.travelSpan() + delta / 96f;
                    fraction -= (float) Math.floor(fraction);
                    bank.scrubTo(lane, (lane.travelStart() + fraction * lane.travelSpan()) / lane.duration, now, true);
                }
                break;
            default: return;
        }
        host.pathsChanged();
    }

    private void selectBank(int deck, int bank, long now) {
        endScrub(deck, now);
        // With a Shift CC, time the normal-display confirmation from release.
        // A shifted key address on its own can still confirm the bank immediately.
        bankUntil[deck] = shift ? Long.MAX_VALUE : now + LCD_HOLD_MS;
        sizeUntil[deck] = 0;
        stripUntil[deck] = 0;
        rearmStrip(deck);
        focus[deck] = bank;
        invalidateDisplay(deck);
        refreshDisplay(deck);
        host.deckFocusChanged();
        FollowPage visible = host.openStripPage();
        if (visible != null) {
            String control = visible == FollowPage.EQ ? "HIGH" : visible == FollowPage.SENDS ? "DELAY" : "LEVEL";
            host.follow(visible, bank, strips[deck][bank], control, -1);
        } else if (banks[bank].noteMode()) {
            followStripSelection(deck);
        }
    }

    private void strip(int source, int bankIndex, int strip, StripControl control, int percent, long now) {
        GestureEngine bank = banks[bankIndex];
        boolean synth = bank.synthMode();
        RoutPercussion kit = bank.percussion;
        RoutMixerEq.Settings eq = (synth ? bank.synth.equalizers : kit.equalizers)[strip];
        RoutMixerEq.Band band = null;
        int mix = -1, bus = -1, current;
        switch (control) {
            case HIGH: case MID: case LOW:
                band = RoutMixerEq.Band.valueOf(control.name());
                current = eq.gain(band) + RoutMixerEq.MAX_GAIN;
                break;
            case MID_FREQ: current = eq.midStep - RoutMixerEq.MIN_MID_STEP; break;
            case ENSEMBLE: current = bank.synth.ensembleSends[strip]; break;
            case DUCK:
                current = synth ? bank.synth.duckKeys[strip] : kit.sends[strip][RoutPercussionMix.DUCK];
                bus = RoutPercussionMix.DUCK;
                break;
            case DRUM: case DELAY: case REVERB:
                bus = RoutPercussionMix.Bus.valueOf(control.name()).ordinal();
                if (control == StripControl.DELAY) mix = NoutParameterClip.DELAY;
                if (control == StripControl.REVERB) mix = NoutParameterClip.REVERB;
                current = synth ? bank.synth.mix[strip][mix] : kit.sends[strip][bus];
                break;
            case LEVEL:
                mix = NoutParameterClip.LEVEL;
                current = synth ? bank.synth.mix[strip][mix] : kit.levels[strip];
                break;
            case PAN:
                mix = NoutParameterClip.PAN;
                current = 100 + (synth ? bank.synth.mix[strip][mix] : kit.pans[strip]);
                break;
            default: throw new AssertionError(control);
        }
        int range = control.range();
        int target = (((bankIndex * 2 + (synth ? 1 : 0)) * PATHS + strip) * STRIP_CONTROLS) + control.ordinal();
        boolean caught = pickup(source, target, Math.round(100f * current / range), percent);
        String name = control == StripControl.MID_FREQ ? "MID FREQ" : control.name();
        FollowPage page = band != null || control == StripControl.MID_FREQ ? FollowPage.EQ
                : control == StripControl.LEVEL || control == StripControl.PAN ? FollowPage.MIX : FollowPage.SENDS;
        follow(page, bankIndex, strip, name);
        if (!caught) return;
        int next = Math.round(range * percent / 100f);
        written[source] = Math.round(100f * next / range);
        if (next == current) return;
        if (band != null || control == StripControl.MID_FREQ) {
            eq = band != null ? eq.edit(band, next - RoutMixerEq.MAX_GAIN)
                    : eq.withMidStep(next + RoutMixerEq.MIN_MID_STEP);
            if (synth) bank.synth.setEq(strip, eq);
            else kit.setEq(strip, eq);
        } else if (synth && control == StripControl.DUCK) {
            host.recordClipMix(bankIndex,true,strip,NoutParameterClip.DUCK,current,next);
            bank.synth.setDuckKey(strip, next);
        } else if (control == StripControl.ENSEMBLE) {
            host.recordClipMix(bankIndex,true,strip,NoutParameterClip.ENSEMBLE,current,next);
            bank.synth.setEnsembleSend(strip, next);
        } else {
            int offset = control == StripControl.PAN ? 100 : 0;
            int value = next - offset;
            if (mix >= 0) host.recordClipMix(bankIndex,synth,strip,mix,current-offset,value);
            if (synth) bank.synth.setMix(strip, RoutSynth.MIX[mix], value);
            else {
                if (bus >= 0) kit.sends[strip][bus] = value;
                else if (control == StripControl.PAN) kit.pans[strip] = value;
                else kit.levels[strip] = value;
                kit.updateMix(strip);
            }
        }
        host.stripChanged(bankIndex, strip, name, next);
    }

    private void send(int deck, int cc, int value) {
        int address = deck * 128 + cc;
        if (sent[address] != value && host.feedback(deck, cc, value)) sent[address] = value;
    }

    private void invalidateDisplay(int deck) {
        sent[deck * 128 + 26] = -1;
        sent[deck * 128 + 27] = -1;
    }

    private void invalidateGroupBars() {
        for (int deck = 0; deck < 2; deck++) {
            sent[deck * 128 + LEVEL_BAR] = -1;
            sent[deck * 128 + FADER] = -1;
        }
    }

    private void refreshGroupBars() {
        RoutBankGroups groups = host.groups();
        for (int deck = 0; deck < 2; deck++) {
            int level = deck == 0 ? groups.one : groups.two;
            if (displayTestUntil != 0) {
                boolean lowBar = shift ? deck == 1 : deck == 0;
                level = lowBar ? 25 : 75;
            }
            int value = midi(level);
            send(deck, LEVEL_BAR, value);
            send(deck, FADER, value);
        }
    }

    void testDisplays(long now) {
        displayTestUntil = now + 10000;
        for (int deck = 0; deck < 2; deck++) {
            invalidateDisplay(deck);
            refreshDisplay(deck);
        }
        invalidateGroupBars();
        refreshGroupBars();
    }

    private void refreshDisplay(int deck) {
        int bankIndex = focus[deck], path = selectedPath(deck);
        GestureEngine bank = banks[bankIndex];
        GestureEngine.LoopSize size = loops[deck].size;
        int normal = sizeUntil[deck] != 0 && size.length > 0 ? size.divisions : path + 1;
        int shifted = bankIndex + 1;
        if (!shift && bankUntil[deck] != 0) normal = shifted;
        if (stripUntil[deck] != 0 && bank.noteMode()) normal = shifted = strips[deck][bankIndex] + 1;
        if (displayTestUntil != 0) {
            normal = deck == 0 ? 2 : 6;
            shifted = deck == 0 ? 3 : 8;
        }
        normal = displayValue(normal, percentDisplay);
        shifted = displayValue(shifted, bankPercentDisplay);
        // Send the visible register last when both need restoring.
        if (shift) {
            send(deck, 26, normal);
            send(deck, 27, shifted);
        } else {
            send(deck, 27, shifted);
            send(deck, 26, normal);
        }
    }

    void refresh() {
        RoutBankGroups groups = host.groups();
        for (int d = 0; d < 2; d++) {
            int b = focus[d], p = paths[d][b];
            GestureEngine bank = banks[b];
            for (int i = 0; i < 4; i++) {
                GestureEngine fixed = banks[4 * d + i];
                send(d, 30 + 2 * i, fixed.noteMode() && fixed.bankMuted ? 127 : 0);
                send(d, 58 + 2 * i, bank.synthMode() && bank.synth.clips.playing && !bank.synth.clipPaused() && !bank.synth.clips.current().lanes.isEmpty() && bank.synth.clips.selected == i ? 127 : 0);
            }
            send(d, 84, loops[d].active() ? 127 : 0);
            send(d, 56, bank.lanes[p].playing ? 127 : 0);
            refreshDisplay(d);
            send(d, FILTER_KEY, bank.noteMode() && sends[d] ? 127 : 0);
            send(d, 52, groups.muted(d + 1) ? 127 : 0);
        }
        refreshGroupBars();
    }
}
