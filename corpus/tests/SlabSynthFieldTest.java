package com.s3g.midixy;

import java.io.*;
import java.util.Arrays;

import static com.s3g.midixy.NoutSamplePatch.*;

public final class SlabSynthFieldTest {
    static void check(boolean value,String message) {
        if(!value) throw new AssertionError(message);
    }
    static double compare(float[] a,float[] b) {
        double sum=0;
        for(int i=0;i<a.length;i++) { double d=a[i]-b[i];sum+=d*d; }
        return sum/a.length;
    }
    static float[] play(NoutCorpus field,NoutSamplePatch patch) {
        SlabEngineTravelTest.Mixer m=new SlabEngineTravelTest.Mixer(field);
        m.set(0,4,patch,0,0);
        float[] out=new float[m.block.length*72];
        for(int i=0;i<72;i++) {
            m.render(); System.arraycopy(m.block,0,out,i*m.block.length,m.block.length);
        }
        m.targets.set(0,null);
        for(int i=0;i<500;i++) m.render();
        for(float sample:m.block) check(Math.abs(sample)<.00001,"release reached silence");
        double stereo=0;
        for(int i=0;i<out.length;i+=2) {
            check(Float.isFinite(out[i]) && Math.abs(out[i])<1 && Math.abs(out[i+1])<1,"bounded stereo audio");
            stereo+=Math.abs(out[i]-out[i+1]);
        }
        if (patch.engine.ladder && patch.values[LINE_WIDTH]==0)
            check(stereo<.0001,"zero width produces mono");
        else check(stereo>.01,"stereo output for "+patch.engine);
        return out;
    }
    static void plateEnvelopes(NoutCorpus field, Engine engine, int gapBlocks) {
        SlabEngineTravelTest.Mixer crossing=new SlabEngineTravelTest.Mixer(field);
        SlabEngineTravelTest.Mixer outgoing=new SlabEngineTravelTest.Mixer(field);
        SlabEngineTravelTest.Mixer incoming=new SlabEngineTravelTest.Mixer(field);
        NoutSamplePatch p=defaults(engine).with(HOLD_FAMILY,1).with(AMP_ATTACK,75)
                .with(AMP_DECAY,120).with(AMP_SUSTAIN,65).with(AMP_RELEASE,260);
        crossing.set(0,2,p,0,0);
        outgoing.set(0,2,p,0,0);
        for(int b=0;b<75;b++) { crossing.render(); outgoing.render(); }
        outgoing.targets.set(0,null);
        if(gapBlocks>0) crossing.targets.set(0,null);
        for(int b=0;b<gapBlocks;b++) { crossing.render(); outgoing.render(); }

        // DRAW keeps the same articulation as the finger slides to the next plate.
        crossing.set(0,9,p,0,0);
        incoming.set(0,9,p,0,0);
        double difference=0, expectedEnergy=0, releaseEnergy=0, attackEnergy=0;
        for(int b=0;b<90;b++) {
            crossing.render(); outgoing.render(); incoming.render();
            // Allow the independent reference path's mixer fader to settle.
            if(b<10) continue;
            for(int i=0;i<crossing.block.length;i++) {
                double a=outgoing.block[i], n=incoming.block[i], expected=a+n;
                difference+=Math.pow(crossing.block[i]-expected,2);
                expectedEnergy+=expected*expected;
                if(b<45-gapBlocks) releaseEnergy+=a*a;
                if(b<45) attackEnergy+=n*n;
            }
        }
        check(releaseEnergy>.001 && attackEnergy>.001,"two independently audible plates "+engine);
        check(difference<.0003*expectedEnergy,"independent attack and release "+engine+" gap "+gapBlocks
                +" error "+difference/expectedEnergy);
        check(compare(crossing.block,incoming.block)<1e-9,"old release ends on time "+engine);

        // Pressure and live controls on a settled plate must not re-open its gate.
        for(int b=0;b<40;b++) {
            crossing.targets.set(0,new NoutCorpusVoices.Target(field,9,127,0,0,(b%9)/8f,p,RoutPercussion.Route.PREVIEW));
            crossing.render(); incoming.render();
            check(compare(crossing.block,incoming.block)<1e-9,"continuous contact retriggered "+engine);
        }
    }

    static void reattackFromSilence(NoutCorpus field,Engine engine) {
        NoutSamplePatch p=defaults(engine).with(AMP_ATTACK,8).with(AMP_DECAY,45)
                .with(AMP_SUSTAIN,0).with(AMP_RELEASE,300).with(HOLD_FAMILY,1);
        SlabEngineTravelTest.Mixer m=new SlabEngineTravelTest.Mixer(field);
        m.set(0,2,p,0,0);
        for(int b=0;b<48;b++) m.render();
        for(float sample:m.block) check(Math.abs(sample)<1e-6,"zero sustain while held");
        m.set(0,7,p,0,0);
        double energy=0;
        for(int b=0;b<12;b++) {
            m.render();
            for(float sample:m.block) energy+=sample*sample;
        }
        check(energy>.01,"sliding out of zero sustain must sound the next plate "+engine);
    }

    static void bankPitchAndRests(NoutCorpus field) throws Exception {
        GestureEngine engine=new GestureEngine();
        engine.setSynth(true,0);
        RoutSynth bank=engine.synth;
        bank.generatedMode=true;
        bank.scale=1; bank.root=2; bank.octave=2; bank.octaves=3;
        int majorMask=0b101010110101;
        int prev=-1;
        for(int slot=0;slot<field.cells;slot++) {
            int cell=SlabSynthAtlas.fieldCell(slot);
            int pitch=bank.fieldPitch(cell);
            check(pitch>=prev && pitch>=38 && pitch<74, "ordered three-octave D field");
            check((majorMask & (1<<((pitch-38)%12)))!=0,"in major scale");
            check(bank.note(cell)==RoutSynth.FIRST_CELL+cell,"contact retains plate identity");
            prev=pitch;
        }
        int low=SlabSynthAtlas.fieldCell(0);
        bank.geometry.update(bank);
        engine.synth.keyboard=true;
        float x=bank.geometry.siteX[low], y=bank.geometry.siteY[low];
        check(bank.toggleSynthRest(low) && bank.noteAt(x,y)==RoutSynth.REST,"draw rest");
        check(engine.beginSynthKey(0,1,false,100,x,y,1)==null,"key on rest");
        check(bank.toggleSynthRest(low) && bank.fieldPitch(low)==38 && bank.noteAt(x,y)>=0,"restore pitched plate");
        GestureEngine.Lane key=engine.beginSynthKey(0,1,false,100,x,y,1);
        check(key!=null && bank.toggleSynthRest(low) && engine.synthNote(key)==RoutSynth.REST,"held key respects edits");
        bank.generatedMode=false;
        check(!bank.restCell(low) && bank.fieldPitch(low)<0,"SYNTH rest and scale stay in domain");
        bank.generatedMode=true;
        bank.scaleField=false;
        check(bank.fieldPitch(low)<0,"source pitch");
        bank.scaleField=true;
        for (int c=0;c<field.cells;c++) if (c!=low && c!=3) bank.toggleSynthRest(c);
        check(!bank.toggleSynthRest(3),"keep one playable plate");
        int[] pitches=new int[field.cells]; Arrays.fill(pitches,SlabSynthAtlas.REST); pitches[3]=55;
        NoutCorpus printed=SlabSynthAtlas.forEngine(Engine.WAVE_GEOMETRY).print(field,defaults(Engine.WAVE_GEOMETRY),pitches);
        check(printed.playableCells()==1 && printed.populated(3) && !printed.populated(4),"printed rest map");

        // An octave in the field uses the same reader increment as the patch pitch dial.
        for (Engine e:GENERATED) {
            int cell=4;
            NoutSamplePatch patch=defaults(e).with(HOLD_FAMILY,1);
            SlabEngineTravelTest.Mixer a=new SlabEngineTravelTest.Mixer(field), b=new SlabEngineTravelTest.Mixer(field);
            b.set(0,cell,patch.with(PITCH,e==Engine.FAULT ? 24 : 12),0,0);
            NoutCorpusVoices.Target t=b.targets.get(0);
            a.targets.set(0,new NoutCorpusVoices.Target(field,cell,t.velocity,t.articulation,t.pathArticulation,
                    t.pressure,patch,t.route,-1,0,-1,t.edgeDepth,t.gesture,60,-1));
            for(int n=0;n<35;n++) {
                a.render();b.render();check(compare(a.block,b.block)<1e-10,"field octave follows engine pitch "+e);
            }
        }
    }

    static int corners(RoutSynthGeometry g,int cell) {
        int n=g.count[cell], corners=0;
        for(int i=0;i<n;i++) {
            int j=(i+1)%n;
            if(Math.hypot(g.x[cell][i]-g.x[cell][j],g.y[cell][i]-g.y[cell][j])>.0001) corners++;
        }
        return corners;
    }
    static void geometry(RoutSynth s,boolean synth) {
        s.generatedMode=synth; s.spectralMode=!synth;
        RoutSynthGeometry g=s.geometry; g.update(s);
        int matching=0;
        for(int i=0;i<g.size;i++) {
            int c=g.cells[i]; check(g.cellAt(g.siteX[c],g.siteY[c])==c,"touch center");
            if(corners(g,c)==(synth?4:6)) matching++;
            for(int k=0;k<g.count[c];k++) {
                float x=g.siteX[c]*.03f+g.x[c][k]*.97f,y=g.siteY[c]*.03f+g.y[c][k]*.97f;
                check(g.cellAt(x,y)==c,"draw and touch match");
            }
        }
        check(matching>=g.size/3,"recognizable tile pattern "+matching+"/"+g.size);
    }
    static void sourceChoices(File assets, NoutCorpus field, Engine engine) throws Exception {
        SlabSynthAtlas atlas=SlabSynthAtlas.forEngine(engine);
        NoutSamplePatch base=defaults(engine).with(FAMILY_REACH,100);
        int first=engine.sourceControl;
        byte[] tags=java.nio.file.Files.readAllBytes(new File(assets,engine.sourceFile+".families").toPath());
        NoutEnginePages.Page page=NoutEnginePages.forEngine(engine)[1];
        check(page.name.equals("SOURCE") && page.controls[0]==first && page.controls[1]==first+1,"source editor "+engine);
        for(int a=0;a<=CONTROLS[first].max;a++) for(int b=0;b<=CONTROLS[first+1].max;b++) {
            NoutSamplePatch patch=base.with(first,a).with(first+1,b);
            NoutSamplePatch held=patch.with(HOLD_FAMILY,1);
            for(int cell=0;cell<field.cells;cell++) {
                int home=atlas.family(field,cell,patch,1,0);
                check(atlas.family(field,cell,held,1,20)==home,"hold matching source");
                for(int event=0;event<15;event++) {
                    int family=atlas.family(field,cell,patch,1,event);
                    check((a==0 || tags[2*family]==a) && (b==0 || tags[2*family+1]==b),"source filter "+engine);
                }
            }
        }
        for(int id=first;id<first+2;id++)
            check(compare(play(field,base.with(id,1)),play(field,base.with(id,CONTROLS[id].max)))>1e-8,
                    "audible source choice "+engine+" "+CONTROLS[id].label);
        if(engine==Engine.LF_SYNTH || engine==Engine.FAULT || engine==Engine.STACK) {
            NoutSamplePatch audible=base.with(first+2,65).with(first+3,70);
            for(int id=first+2;id<=first+3;id++)
                check(compare(play(field,audible.with(id,CONTROLS[id].min)),play(field,audible.with(id,CONTROLS[id].max)))>1e-9,
                        "audible live control "+engine+" "+CONTROLS[id].label);
        }
    }

    static void lfHeadroom(NoutCorpus field) {
        short[] pcm=SlabSynthAtlas.forEngine(Engine.LF_SYNTH).units.pcm;
        int length=2*SlabSynthAtlas.FRAMES;
        for(int start=0;start<pcm.length;start+=length) {
            double power=0;
            for(int i=start;i<start+length;i++) {
                double sample=pcm[i]/32768.0;
                check(Math.abs(sample)<=.621,"LF source peak"); power+=sample*sample;
            }
            check(power/length<=.331*.331,"LF source RMS");
        }
        SlabEngineTravelTest.Mixer mixer=new SlabEngineTravelTest.Mixer(field);
        NoutSamplePatch patch=defaults(Engine.LF_SYNTH).with(VISIT,2).with(GRAIN_OVERLAP,6)
                .with(LF_FOCUS,100).with(HOLD_FAMILY,1);
        for(int lane=0;lane<6;lane++) mixer.set(lane,4,patch,0,0);
        double peak=0;
        for(int b=0;b<180;b++) {
            mixer.render();
            for(float value:mixer.block) peak=Math.max(peak,Math.abs(value));
        }
        check(peak>.1 && peak<=.841,"six coincident LF paths peak "+peak);
    }

    static void sixPaths(NoutCorpus field) {
        SlabEngineTravelTest.Mixer m=new SlabEngineTravelTest.Mixer(field);
        long[] times=new long[800];
        double energy=0;
        for(int b=-160;b<times.length;b++) {
            if((b & 15)==0) for(int lane=0;lane<6;lane++) {
                Engine e=GENERATED[lane%GENERATED.length];
                NoutSamplePatch p=defaults(e).with(VISIT,2).with(GRAIN_OVERLAP,6)
                        .with(PITCH,lane*3-5).with(DENSITY,18).with(CELL_FADE,80)
                        .with(e.firstAxis+1,Math.floorMod(b+lane,101))
                        .with(e.ladder ? LINE_TONE : GEO_HOLD,63)
                        .with(e.ladder ? LINE_RESONANCE : GEO_RECTIFY,37)
                        .with(e.ladder ? LINE_DRIVE : GEO_EDGE,45);
                m.set(lane,Math.floorMod(b/16+lane,field.cells),p,0,0);
            }
            long start=System.nanoTime(); m.render(); long elapsed=System.nanoTime()-start;
            if(b>=0) times[b]=elapsed;
            for(float value:m.block) { check(Float.isFinite(value),"six-path live edits"); energy+=value*value; }
        }
        check(energy>1,"six active paths audible"); Arrays.sort(times);
        System.out.printf(java.util.Locale.ROOT,"Six mixed SYNTH paths, pitched 4x clouds, live edits: p95 %.0f us per 192 frames on host%n",times[760]/1e3);
    }

    public static void main(String[] args) throws Exception {
        SlabSynthAtlas.load(name -> new FileInputStream(new File(args[0],name)));
        NoutCorpus field=SlabSynthAtlas.field();
        check(field.cells==32 && field.playableCells()==32,"factory field");
        try(DataInputStream in=new DataInputStream(new FileInputStream(args[1]+"/v60-synth.scene"))) {
            RoutSynth old=GestureScenes.read(in).synth;
            check(old.generatedMode && !old.scaleField && old.synthRests.isEmpty(),"existing synth field keeps source tuning");
            check(old.samplePatch(5).values[MESH]==77 && old.clips.slots[2].value(5*NoutParameterClip.STRIDE+MESH,24,0)==13,
                    "existing synth sound and recorded knob retain their IDs");
        }
        bankPitchAndRests(field);
        for(Engine e:GENERATED) {
            NoutSamplePatch p=defaults(e);
            int first=e.ladder ? LINE_TONE : GEO_HOLD;
            for(int id=first;id<first+4;id++) {
                double delta=compare(play(field,p.with(id,CONTROLS[id].min)),play(field,p.with(id,CONTROLS[id].max)));
                check(delta>1e-9,"audible source DSP control "+CONTROLS[id].label+" "+delta);
            }
            reattackFromSilence(field,e);
            plateEnvelopes(field,e,0);
            plateEnvelopes(field,e,18);
            float[] audio=play(field,p);
            int axis=e.firstAxis;
            int count=axis>=SYNTH_SHAPE_PARAMETERS ? 4 : 3;
            for(int i=axis;i<axis+count;i++) {
                check(compare(play(field,p.with(i,0)),play(field,p.with(i,100)))>1e-8,"audible axis "+CONTROLS[i].label);
            }
            check(compare(audio,play(field,p))<1e-12,"repeatable field");
            SlabSynthAtlas a=SlabSynthAtlas.forEngine(e);
            NoutCorpus rendered=a.print(field,p);
            check(rendered.count==32 && rendered.pcm.length==32*2*SlabSynthAtlas.FRAMES,"printed plates");
            File library=new File(args[0],"prints");
            NoutCorpus.Source saved=NoutPlateFile.save(library,e.label,rendered);
            NoutCorpus reopened=NoutPlateFile.read(new File(new File(library,saved.id),"00.wav"));
            check(Arrays.equals(reopened.pcm,rendered.pcm) && reopened.neighbor(31,0)==31,"printed WAV and cue map recall");
            check(a.family(field,9,p.with(HOLD_FAMILY,1),1,99)==a.home(field,9),"hold family");
            check(NoutBrowserSounds.engines(false,e).length==5,"synth browser domain");
        }
        for(Engine e:GENERATED) sourceChoices(new File(args[0]),field,e);
        lfHeadroom(field);
        sixPaths(field);
        GestureEngine b=new GestureEngine(); b.setSynth(true,0);
        b.synth.corpus=field;
        geometry(b.synth,false); geometry(b.synth,true);
        b.synth.corpus=null;
        b.synth.geometryRevision++;
        geometry(b.synth,true);
        boolean[] occupied=new boolean[field.cells];
        for(int i=0;i<field.cells;i++) {
            int logical=SlabSynthAtlas.fieldCell(i);
            check(!occupied[logical],"unique generated plate in similarity layout");
            occupied[logical]=true;
        }
        b.synth.setSamplePatch(5,defaults(Engine.WAVE_GEOMETRY).with(MESH,80));
        b.synth.setSamplePatch(1,defaults(Engine.LF_SYNTH).with(LF_FOCUS,84));
        b.synth.setSamplePatch(2,defaults(Engine.FAULT).with(FAULT_RECEIVER,91));
        b.synth.setSamplePatch(3,defaults(Engine.STACK).with(STACK_AIR,53));
        int rigKey=3*NoutParameterClip.STRIDE+STACK_AIR;
        b.synth.clips.slots[1].record(rigKey,24,53,81,true);
        b.synth.toggleSynthRest(11);
        b.synth.scale=5; b.synth.octaves=3; b.synth.root=7;
        int key=5*NoutParameterClip.STRIDE+GEO_HOLD;
        b.synth.clips.slots[2].record(key,24,80,13,true);
        GestureScenes.Scene scene=new GestureScenes.Scene(b.snapshot(),40,b.snapshotGroupMotions(),b.snapshotGroupBlends(),null,b.synth);
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        GestureScenes.write(new DataOutputStream(data),scene);
        GestureScenes.Scene read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==64 && read.synth.clips.slots[1].value(rigKey,24,0)==81
                && scene.sameEdit(read) && read.synth.generatedMode && read.synth.samplePatch(5).values[MESH]==80
                && read.synth.restCell(11) && read.synth.scale==5 && read.synth.root==7 && read.synth.octaves==3
                && read.synth.clips.slots[2].value(key,24,0)==13,"scene and last-path clip recall");
        b.synth.setSamplePatch(1,b.synth.samplePatch(1).with(LF_STRIKE,2).with(LF_MOTION_RATE,345));
        int newKey=5*NoutParameterClip.STRIDE+GEO_TENSION;
        b.synth.clips.slots[3].record(newKey,24,0,2,true);
        scene=new GestureScenes.Scene(b.snapshot(),40,b.snapshotGroupMotions(),b.snapshotGroupBlends(),null,b.synth);
        data.reset();
        GestureScenes.write(new DataOutputStream(data),scene);
        read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==65 && scene.sameEdit(read) && read.synth.samplePatch(1).values[LF_MOTION_RATE]==345
                && read.synth.clips.slots[3].value(newKey,24,0)==2,"native source and clip recall");
        System.out.println("PASS native source families, distinct live controls, six-path LF headroom and source automation");
        System.out.println("PASS scale, octave range, authored rests, tuned print, eight source controls, generated stereo engines, live DSP axes, family hold, print, scene/clip recall and field hit tests");
    }
}
