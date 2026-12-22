package com.s3g.midixy;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class RoutBankGroupsTest {
    private static void check(boolean yes, String label) {
        if (!yes) throw new AssertionError(label);
    }

    private static GestureScenes.Scene recall(GestureScenes.Scene scene) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        GestureScenes.write(new DataOutputStream(bytes), scene);
        return GestureScenes.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
    }

    private static void sceneAndMidi() throws IOException {
        GestureEngine engine = new GestureEngine();
        GestureScenes.Scene scene = new GestureScenes.Scene(engine.snapshot(), 40,
                engine.snapshotGroupMotions(), engine.snapshotGroupBlends());
        check(recall(scene).groups.same(RoutBankGroups.DIRECT), "old scene opens direct");
        RoutBankGroups mix = RoutBankGroups.DIRECT.split().assign(7, 0).level(1, 75).level(2, 45).fade(true, 50);
        check(Math.abs(mix.gain(0) - .75 * Math.sqrt(.5)) < 1e-6 && mix.gain(7) == 1, "trim, curve, direct");
        check(mix.fade(false, 97).gain(4) == .45f && mix.fade(true,100).gain(0) == 0, "bypass and endpoints");
        GestureScenes.Scene saved = scene.withGroups(mix);
        check(!saved.sameEdit(scene) && mix.same(recall(saved).groups), "history and scene round trip");
        List<RoutModulation.Mapping> routes = new ArrayList<>();
        for (int t = RoutModulation.MIX_BASE; t <= RoutModulation.GROUP_MUTE_2; t++)
            routes.add(new RoutModulation.Mapping("Deck", 128 + t - RoutModulation.MIX_BASE, t, RoutModulation.Mode.RANGE, 100, 0, 50));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        RoutModulation.writeMappings(new DataOutputStream(bytes), routes, true);
        check(routes.equals(RoutModulation.readMappings(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())), true)), "MIDI Learn persistence");
        bytes.reset();
        RoutModulation.writeMappings(new DataOutputStream(bytes), routes, false);
        try {
            RoutModulation.readMappings(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())), false);
            throw new AssertionError("external mixer target accepted in an internal wire");
        } catch (IOException expected) { }
    }

    private static void render() {
        int rate = 48000, frames = RoutPercussionMix.BLOCK;
        AtomicIntegerArray notes = new AtomicIntegerArray(RoutSynthVoices.SLOTS);
        AtomicReferenceArray<RoutPercussion.Route> routes = new AtomicReferenceArray<>(RoutSynthVoices.SLOTS);
        RoutSynth synth = new RoutSynth();
        int second = GestureEngine.LANES * 4;
        routes.set(0, synth.routes[0]);
        routes.set(second, synth.routes[0]);
        notes.set(0, RoutSynthVoices.target(0, 55, 110, .7f));
        notes.set(second, RoutSynthVoices.target(0, 67, 110, .7f));
        RoutDrumSynth audio = new RoutDrumSynth(rate, null, new RoutSynthVoices(rate, notes, routes));
        RoutDrumSynth.BankPeaks meters = new RoutDrumSynth.BankPeaks(rate);
        audio.meter(meters);
        float[] sound = new float[2 * frames];
        for (int endpoint : new int[]{0,100,0}) {
            audio.bankGroups = RoutBankGroups.DIRECT.split().fade(true,endpoint);
            for (int block=0; block<14; block++) {
                meters.begin();
                audio.render(sound,0,7);
                audio.render(sound,7,frames);
            }
            meters.clear();
            float[] peaks = meters.measure();
            int on = endpoint == 0 ? 0 : 4, off = 4-on;
            check(peaks[2*on] > .001f && peaks[2*off] == 0f, "held notes follow the crossfader");
            check(peaks[2*(GestureEngine.MIDI_BANKS + (endpoint == 0 ? 0 : 1))] == peaks[2*on], "group sum meter");
        }
        RoutBankGroups.Ramp ramp = new RoutBankGroups.Ramp(rate);
        ramp.begin(RoutBankGroups.DIRECT.split().fade(true,100), 10);
        check(ramp.at(0,0) > .99f && ramp.at(0,9) < ramp.at(0,0) && ramp.at(-1,5) == 1f, "smooth fade, independent preview");
    }

    private static final int FRAMES = RoutPercussionMix.BLOCK;
    private static final RoutBankGroups GROUPS = RoutBankGroups.DIRECT.split().assign(2,0).assign(3,0);
    private static final RoutPercussionMix.Bus DUCK = RoutPercussionMix.Bus.DUCK;

    private static void recallPerformance() throws IOException {
        GestureEngine engine = new GestureEngine(0);
        RoutSynth synth = new RoutSynth();
        synth.setDuckKey(2, 83);
        NoutParameterClip clip = synth.clips.current();
        int key = NoutParameterClip.mixKey(2,NoutParameterClip.DUCK);
        check(NoutParameterClip.mixKey(1,NoutParameterClip.LEVEL) == 0x4005, "old mixer IDs");
        clip.record(key, 10, 0, 92, true);
        GestureScenes.Scene bank = new GestureScenes.Scene(engine.snapshot(), 40, engine.snapshotGroupMotions(),
                engine.snapshotGroupBlends(), null, synth, RoutModulation.Config.DEFAULT);
        RoutBankGroups groups = GROUPS.mute(2,true);
        GestureScenes.Scene restored = recall(GestureScenes.Scene.withBanks(new GestureScenes.Scene[]{bank},
                0, 97, 88, RoutPercussionMix.Settings.DEFAULT.edit(DUCK,8,1)).withGroups(groups));
        RoutSynth saved = restored.bank(0).synth;
        check(restored.groups.same(groups) && restored.effects.grouped(DUCK) && saved.duckKeys[2]==83
                && saved.clips.current().value(key,10,0)==92, "scope, mutes, key and recorded automation recall");
    }

    private static void sharedTails() {
        RoutPercussionMix stable = new RoutPercussionMix(48000), switched = new RoutPercussionMix(48000);
        RoutBankGroups.Ramp ramp = new RoutBankGroups.Ramp(48000);
        float[] reference = new float[2 * FRAMES], actual = new float[2 * FRAMES], sends = {0, 0, 1, 1};
        double tailEnergy = 0;
        for (int block = 0; block < 180; block++) {
            ramp.begin(block < 2 ? GROUPS : GROUPS.mute(1, true), FRAMES);
            if (block == 2 || block == 15) switched.configure(RoutPercussionMix.Settings.DEFAULT.edit(DUCK,8,block == 2 ? 1 : 0), RoutPercussion.DEFAULT_BPM);
            stable.begin(FRAMES, ramp);
            switched.begin(FRAMES, ramp);
            if (block == 0) {
                stable.add(0, 0, .8f, -.6f, sends);
                switched.add(0, 0, .8f, -.6f, sends);
            }
            stable.render(reference, 0, FRAMES);
            switched.render(actual, 0, FRAMES);
            for (int i = 0; i < reference.length; i++) {
                check(Math.abs(reference[i] - actual[i]) < 1e-6, "scope switches preserve shared returns");
                if (block > 15) tailEnergy += actual[i] * actual[i];
            }
        }
        check(tailEnergy > .001, "shared wet returns continue after origin group mutes");
    }

    private static void movingKey() {
        RoutPercussionMix mixer = new RoutPercussionMix(48000);
        mixer.configure(RoutPercussionMix.Settings.DEFAULT.edit(DUCK,8,1).edit(DUCK, 0, 100).edit(DUCK, 1, -60)
                .edit(DUCK, 2, 1).edit(DUCK, 3, 0).edit(DUCK, 4, 10), 120);
        RoutBankGroups.Ramp ramp = new RoutBankGroups.Ramp(48000);
        float[] key = {0, 1, 0, 0}, dry = new float[4], output = new float[2 * FRAMES];
        for (int block = 0; block < 45; block++) {
            // Two Direct banks share a detector. Move the key into G1, then mute G1.
            RoutBankGroups membership = block < 8 ? GROUPS : GROUPS.assign(2, 1);
            ramp.begin(block < 25 ? membership : membership.mute(1, true), FRAMES);
            mixer.begin(FRAMES, ramp);
            for (int frame = 0; frame < FRAMES; frame++) {
                mixer.add(2, frame, .5f, 0, key);
                mixer.add(3, frame, 0, .1f, dry);
            }
            mixer.render(output, 0, FRAMES);
            if (block == 7) check(output[1] < .014f, "Direct banks duck one another");
            if (block == 44) check(output[0] == 0 && output[1] > .099f,
                    "live reassign releases old target and mute stops the reassigned bank");
        }
    }

    public static void main(String[] args) throws Exception {
        sceneAndMidi();
        recallPerformance();
        sharedTails();
        movingKey();
        render();
        System.out.println("Bank groups, MIDI targets and held-voice crossfade passed.");
    }
}
