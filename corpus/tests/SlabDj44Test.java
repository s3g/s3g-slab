package com.s3g.midixy;

public final class SlabDj44Test implements RoutDj44.Host {
    private final GestureEngine[] banks = new GestureEngine[8];
    private final int[][] leds = new int[2][128];
    private RoutBankGroups group = RoutBankGroups.DIRECT;
    private RoutDj44 dj;
    private long now = 500;
    private int main = 100;
    private boolean recording;
    private boolean feedbackAvailable = true;
    private int sent, sceneDelta, loads, focusUpdates;

    private int reveals, shownBank, shownStrip, pickup;
    private RoutDj44.FollowPage page, openPage;
    private String control;

    public static void main(String[] args) {
        clearLastPlayingPath(false);
        clearLastPlayingPath(true);
        new SlabDj44Test().ringsAndMidi();
        SlabDj44Test surface = new SlabDj44Test();
        surface.groupFaderBars();
        new SlabDj44Test().clipAndSends();
        System.out.println("SLAB Rings, DJ44 transport ownership, deck feedback and group reassignment passed.");
    }
    private void setup() {
        for (int i = 0; i < banks.length; ++i) {
            GestureEngine bank = banks[i] = new GestureEngine(i);
            bank.synth = new RoutSynth();
            bank.synth.enabled = true;
            bank.synth.spectralMode = i % 3 == 1;
            bank.synth.generatedMode = i % 3 == 2;
            group = group.assign(i, i == 7 ? 0 : (i % 2 + 1));
            bank.fillRandomPaths(42, .5f, 10);
        }
        dj = new RoutDj44(banks, this);
    }
    private void clipAndSends() {
        setup();
        group = group.split();
        RoutSynth synth = banks[0].synth;
        synth.clips.slots[2].record(NoutParameterClip.mixKey(0,NoutParameterClip.PAN),0,0,72,true);
        recording = true;
        press(0,62);
        check(synth.clips.selected == 0, "protect the bank's active take");
        recording = false;
        press(0,62);
        dj.refresh();
        check(synth.clips.selected == 2 && synth.clipTick(now - 1) == 0 && leds[0][62] == 127, "populated hotcue launches from its beginning");
        press(0,60);
        check(synth.clips.selected == 2, "empty hotcue preserves playback");
        press(0,50);
        cc(0,20,0);
        cc(0,20,127);
        check(synth.duckKeys[0] == 100 && synth.routes[0].key == 1, "Filter assigns Duck Key in Sends");
        press(0,52);
        check(group.muted(1) && !group.muted(2), "Kill mutes the deck group");
    }

    private static void clearLastPlayingPath(boolean separateBanks) {
        GestureEngine first = new GestureEngine(0);
        GestureEngine second = separateBanks ? new GestureEngine(1) : first;
        GestureEngine[] banks = separateBanks ? new GestureEngine[]{first, second} : new GestureEngine[]{first};
        GestureEngine.GroupLoop loop = new GestureEngine.GroupLoop(banks, 1);
        RoutBankGroups groups = RoutBankGroups.DIRECT;
        check(loop.availability(groups) == GestureEngine.GroupLoop.Availability.UNASSIGNED, "empty group");
        groups = groups.assign(0, 1);
        if (separateBanks) groups = groups.assign(1, 1);
        check(loop.availability(groups) == GestureEngine.GroupLoop.Availability.IDLE, "assigned group is idle");
        java.util.List<GestureEngine.Sample> path = java.util.Arrays.asList(
                new GestureEngine.Sample(0, 0, .25f, .5f, 1, 0),
                new GestureEngine.Sample(1000, 1, .75f, .5f, 1, 0));
        GestureEngine.Lane playing = first.lanes[0], paused = second.lanes[1];
        first.putGeneratedPath(playing, path, 1000, 0, true);
        second.putGeneratedPath(paused, path, 1000, 0, true);
        check(loop.availability(groups) == GestureEngine.GroupLoop.Availability.READY, "capture available");
        loop.markIn(groups, 100);
        loop.markOut(500);
        second.toggle(paused, 550);
        first.clear(playing, 600);
        check(loop.active() && loop.availability(groups) == GestureEngine.GroupLoop.Availability.IDLE,
                "clearing the last playing path retains paused members");
        loop.markIn(groups, 800);
        second.toggle(paused, 835);
        second.tick(835);
        check(loop.active() && Math.abs(second.playhead(paused) - .2f) < .001f, "idle time does not advance the loop");
    }

    private void ringsAndMidi() {
        setup();
        group = group.split();
        GestureEngine.GroupLoop[] loops = {new GestureEngine.GroupLoop(banks,1), new GestureEngine.GroupLoop(banks,2)};
        dj = new RoutDj44(banks,this,loops);
        for (int b : new int[]{0,1,4}) {
            GestureEngine bank = banks[b];
            GestureEngine.Lane lane = bank.lanes[0];
            if (!lane.playing) bank.toggle(lane,now);
        }
        loops[0].markIn(group,now);
        now += 240;
        press(0,46);
        check(loops[0].active() && banks[1].bankLoop.active() && !banks[4].bankLoop.active(),"Rings In and DJ Out share G1");
        loops[0].resize(-1,++now);
        check(loops[0].size.divisions==1,"Rings resize");
        dj.refresh();
        check(leds[0][84]==127,"active loop LED");
        press(0,46);
        check(!loops[0].active(), "Out exits");
        press(0,84);
        check(loops[0].active(),"size press recalls touch loop");
        for (int i = 0; i < banks.length; i++) {
            if (group.group(i) != 1) continue;
            for (GestureEngine.Lane lane : banks[i].lanes) if (lane.playing) banks[i].toggle(lane, ++now);
        }
        press(0, 44); // An idle MIDI In cannot take ownership of a touch loop.
        dj.disconnect(++now);
        check(loops[0].active(),"touch loop survives controller disconnect");
        group = group.assign(1,0);
        dj.groupAssignmentsChanged(group,++now);
        check(!banks[1].bankLoop.marked() && banks[0].bankLoop.active(),"reassignment releases only the departing bank");
    }

    private void checkBars(int left, int right, String action) {
        check(leds[0][22] == left && leds[0][88] == left
                && leds[1][22] == right && leds[1][88] == right, action);
    }

    private void groupFaderBars() {
        setup();
        group = group.level(1, 50).level(2, 0);
        dj.tick(now); dj.refresh();
        checkBars(64, 0, "each deck receives its own saved group level on both bar registers");
        cc(0, 22, 1); dj.refresh();
        checkBars(64, 0, "before pickup the left bar shows the stored level");
        cc(0, 22, 64); cc(0, 22, 127);
        cc(1, 22, 0); cc(1, 22, 64); dj.refresh();
        checkBars(127, 64, "hardware faders update both feedback addresses independently");
        group = group.level(1, 25).level(2, 100).mute(1, true).fade(true, 100);
        dj.refresh();
        checkBars(32, 127, "Thor mixer edits report the group fader positions even when muted or faded");
        leds[0][88] = leds[1][22] = 0;
        cc(2, 92, 127); dj.refresh();
        checkBars(32, 127, "a new hardware bar mode restores the current values");
        check(group.cross == 100, "bar mode notification leaves crossfade unchanged");

        dj.testDisplays(now);
        checkBars(32, 95, "display test sets different heights");
        cc(0, 116, 127);
        checkBars(95, 32, "Shift swaps both bars during the display test");
        cc(0, 116, 0);
        check(group.one == 25 && group.two == 100, "display test leaves audio levels untouched");
        group = group.level(2, 50);
        now += 10001; dj.tick(now); dj.refresh();
        checkBars(32, 64, "test ends at the current mixer values including edits during the test");
        feedbackAvailable = false;
        group = group.level(1, 0);
        dj.refresh();
        feedbackAvailable = true;
        dj.refresh();
        checkBars(0, 64, "failed group bar sends are retried");
    }


    private void cc(int deck, int cc, int value) { dj.cc(deck * 128 + cc, value, ++now); }
    private void press(int deck, int control) { cc(deck, control, 127); cc(deck, control, 0); }
    private static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }

    public RoutBankGroups groups() { return group; }
    public void mix(int t, int v) {
        if (t < RoutModulation.GROUP_1) {
            GestureEngine bank = banks[t - RoutModulation.MIX_BASE];
            if (bank.synthMode()) bank.synth.setBankLevel(v); else bank.percussion.bankLevel = v;
        } else if (t <= RoutModulation.GROUP_2) group = group.level(t - RoutModulation.GROUP_1 + 1, v);
        else if (t >= RoutModulation.GROUP_MUTE_1) group = group.mute(t - RoutModulation.GROUP_MUTE_1 + 1, v >= 50);
        else if (t == RoutModulation.CROSS_ENABLE) group = group.fade(v > 0, group.cross);
        else if (t == RoutModulation.CROSSFADE) group = group.fade(group.enabled, v);
        else banks[t - RoutModulation.BANK_MUTE].setBankMuted(v > 0);
    }
    public void toggleStripMute(int b, int p) { banks[b].toggleStripMute(p); }
    public RoutDj44.FollowPage openStripPage() { return openPage; }

    public void follow(RoutDj44.FollowPage page, int bank, int strip, String control, int pickup) {
        reveals++;
        this.page = page;
        shownBank = bank;
        shownStrip = strip;
        this.control = control;
        this.pickup = pickup;
    }

    private void expect(RoutDj44.FollowPage wanted, int bank, int strip, String parameter) {
        check(page == wanted && shownBank == bank && shownStrip == strip && control.equals(parameter),
                "follow expected " + wanted + " " + bank + "/" + strip + " " + parameter);
    }

    public int mainLevel() { return main; }
    public void setMainLevel(int value) { main = value; }
    public boolean launchClip(int bank,int slot,long now) { return banks[bank].synth.launchClip(slot, now, recording); }
    public void recordClipMix(int bank,boolean synth,int strip,int control,int before,int value) {}
    public void stripChanged(int b, int p, String c, int value) {}
    public void pathsChanged() {}
    public void deckFocusChanged() { focusUpdates++; }
    public void scenes(int d) { if (d == 0) loads++; else sceneDelta += d; }
    public boolean feedback(int d, int cc, int v) {
        if (!feedbackAvailable) return false;
        leds[d][cc] = v;
        sent++;
        return true;
    }
}
