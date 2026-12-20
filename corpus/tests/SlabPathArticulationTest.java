package com.s3g.midixy;

import java.io.*;
import static com.s3g.midixy.NoutSamplePatch.*;
import static com.s3g.midixy.SlabEngineTravelTest.check;

public final class SlabPathArticulationTest {
    private static NoutSamplePatch playing(GestureEngine bank,GestureEngine.Lane lane,NoutSamplePatch patch,long now) {
        return lane.expression.apply(bank,lane,bank.synthNote(lane)-RoutSynth.FIRST_CELL,patch,now);
    }

    private static void gestures(NoutCorpus field) {
        GestureEngine b=new GestureEngine();
        b.setSynth(true,0);
        b.synth.corpus=field;
        b.synth.geometry.update(b.synth);
        GestureEngine.Lane lane=b.lanes[0];
        float x=b.synth.geometry.siteX[0], y=b.synth.geometry.siteY[0];
        NoutSamplePatch base=defaults(Engine.GRAINS), speed=base.with(PATH_INPUT,1).with(PATH_DEPTH,100);
        b.begin(lane,4,true,100,x,y,.5f);
        check(playing(b,lane,base,100)==base,"Off leaves original sound untouched");
        check(playing(b,lane,speed,100).value(DENSITY)==base.value(DENSITY),"no velocity on initial contact");
        b.move(lane,120,x+.08f,y,.5f);
        float fast=playing(b,lane,speed,120).value(DENSITY);
        check(fast>base.value(DENSITY),"finger movement opens grain density");
        for(int t=136;t<=440;t+=16) playing(b,lane,speed,t);
        check(playing(b,lane,speed,441).value(DENSITY)<fast,"speed settles while the finger stops");
        b.move(lane,460,x+.12f,y,.5f);
        b.end(lane,500,true);
        boolean moving=false;
        for(int t=500;t<1300;t+=16) {
            b.tick(t);
            moving|=playing(b,lane,speed,t).value(DENSITY)>base.value(DENSITY)+1;
        }
        check(moving,"recorded path articulates on playback");

        NoutSamplePatch edge=base.with(PATH_INPUT,2).with(PATH_DEPTH,-100);
        b.begin(b.lanes[1],5,false,1400,x,y,.5f);
        GestureEngine.Lane other=b.lanes[1];
        check(playing(b,other,edge,1400).value(DENSITY)==base.value(DENSITY),"neutral at plate center");
        int neighbor=b.synth.geometry.neighbor[0];
        float bx=(x+b.synth.geometry.siteX[neighbor])*.5f,by=(y+b.synth.geometry.siteY[neighbor])*.5f;
        check(b.synth.geometry.edgeAmount(0,bx,by)>.99f,"geometric edge");
        b.synth.cellSize[0]=25;b.synth.geometryRevision++;b.synth.geometry.updateSites(b.synth);
        check(b.synth.geometry.edgeAmount(0,bx,by)<.99f,"weighted edge follows resized plate");
        b.move(other,1450,bx,by,.5f);
        check(playing(b,other,edge,1450).value(DENSITY)<base.value(DENSITY),"edge reduces density with negative depth");
        other.keyNote=RoutSynth.FIRST_CELL;
        check(playing(b,other,edge,1460)==edge,"discrete keys do not invent a drawn edge");
        NoutSamplePatch dwell=base.with(PATH_INPUT,3).with(PATH_DEPTH,100);
        playing(b,other,dwell,1500);
        check(playing(b,other,dwell,2000).value(DENSITY)>base.value(DENSITY),"held key accumulates dwell");
        other.keyPress++;
        check(playing(b,other,dwell,2001).value(DENSITY)==base.value(DENSITY),"reattack resets dwell");
        other.gate=false;
        check(playing(b,other,dwell,2200)==dwell,"release clears modulation");
    }

    private static void audio(NoutCorpus field,Engine engine) {
        GestureEngine bank=new GestureEngine(); bank.setSynth(true,0); bank.synth.corpus=field;
        bank.synth.generatedMode=engine.generated(); bank.synth.spectralMode=engine.points();
        GestureEngine.Lane lane=bank.lanes[0]; lane.gate=true; lane.keyNote=RoutSynth.FIRST_CELL;
        NoutSamplePatch p=defaults(engine).with(PATH_INPUT,3);
        for(int choice=0;choice<3;choice++) {
            int id=SlabPathArticulation.destination(engine,choice);
            boolean found=false;
            for(NoutEnginePages.Page page:NoutEnginePages.forEngine(engine))
                for(int control:page.controls) found|=control==id;
            check(found || id==FILTER_CUTOFF,"destination is an editable engine parameter "+engine);
            int min=CONTROLS[id].min, max=NoutEnginePages.sliderMax(engine,id);
            p=p.with(PATH_DEST,choice).with(PATH_DEPTH,p.value(id)>(min+max)*.5f?-90:90);
            lane.expression.reset();
            playing(bank,lane,p,0);
            NoutSamplePatch mod=playing(bank,lane,p,1000);
            check(mod.value(id)!=p.value(id) && mod.value(id)>=min && mod.value(id)<=max,"destination range "+engine);
            SlabEngineTravelTest.Mixer a=new SlabEngineTravelTest.Mixer(field),b=new SlabEngineTravelTest.Mixer(field);
            a.set(0,0,p,0,0);b.set(0,0,mod,0,0);
            double diff=0;
            for(int n=0;n<90;n++) {
                a.render(); b.render();
                for(int i=0;i<a.block.length;i++) {
                    double d=a.block[i]-b.block[i];
                    check(Double.isFinite(d),"finite "+engine);
                    diff+=d*d;
                }
            }
            check(diff>.000001,"audible destination "+engine+" "+CONTROLS[id].label+" delta "+diff);
        }
    }

    private static void clipAndPath(NoutCorpus field) {
        GestureEngine bank=new GestureEngine(); bank.setSynth(true,0); bank.synth.corpus=field;
        RoutSynth synth=bank.synth;
        NoutSamplePatch sound=defaults(Engine.GRAINS).with(PATH_INPUT,3).with(PATH_DEPTH,50);
        synth.setSamplePatch(0,sound);
        NoutParameterClip clip=synth.clips.current();
        clip.record(DENSITY,0,26,35,true);
        clip.record(PITCH,0,0,2,true);
        clip.record(PITCH,NoutParameterClip.TICKS/2,2,9,false);
        synth.clipStart=0; synth.clips.playing=true;
        GestureEngine.Lane lane=bank.lanes[0]; lane.gate=true;lane.keyNote=RoutSynth.FIRST_CELL;
        playing(bank,lane,synth.playingPatch(0,0,false),0);
        NoutSamplePatch automated=synth.playingPatch(0,1000,false);
        NoutSamplePatch expressed=playing(bank,lane,automated,1000);
        float expected=(35+NoutEnginePages.sliderMax(Engine.GRAINS,DENSITY))*.5f;
        check(Math.abs(expressed.value(DENSITY)-expected)<.01,"depth uses automated base");
        check(expressed.value(PITCH)==automated.value(PITCH) && expressed.glidePitch==automated.glidePitch,
                "other automated controls preserve their fractional values and glide");
        check(synth.samplePatch(0)==sound && clip.lanes.size()==2,"gestures leave sound and automation untouched");
        check(playing(bank,lane,automated,1000)==expressed,"steady gestures reuse the playback patch");
    }

    private static NoutSamplePatch three(Engine engine) {
        return defaults(engine).with(PATH_INPUT,1).with(PATH_INPUT_2,2).with(PATH_INPUT_3,3)
                .with(PATH_DEPTH,80).with(PATH_DEPTH_2,70).with(PATH_DEPTH_3,60);
    }

    private static void ownership() {
        NoutSamplePatch p=three(Engine.GRAINS);
        check(SlabPathArticulation.activeRows(p)==7,"one mapping per row");
        check(java.util.Arrays.equals(SlabPathArticulation.choices(p,PATH_DEST_3),new int[]{2}),"last destination chooser");
        check(java.util.Arrays.equals(SlabPathArticulation.choices(p,PATH_INPUT_3),new int[]{0,3}),"last source chooser");
        check(SlabPathArticulation.edit(p,PATH_DEST_3,1)==p,"cannot claim a higher destination");
        NoutSamplePatch higher=SlabPathArticulation.edit(p,PATH_DEST,1);
        check(higher.values[PATH_INPUT_2]==0 && higher.values[PATH_INPUT_3]==3,"higher edit clears only displaced route");
        NoutSamplePatch restored=SlabPathArticulation.edit(higher,PATH_INPUT_2,2);
        check(restored.values[PATH_DEST_2]==0 && SlabPathArticulation.activeRows(restored)==7,"enable row with a free destination");
        NoutSamplePatch raw=p.with(PATH_DEST_2,0).with(PATH_INPUT_3,2);
        check(SlabPathArticulation.activeRows(raw)==5,"blocked automation does not reserve a source");
        check(SlabPathArticulation.activeRows(p.with(PATH_DEPTH,0).with(PATH_DEST_3,0))==3,"zero depth retains ownership");
        check(SlabPathArticulation.activeRows(p.with(PATH_INPUT,0).with(PATH_DEST_3,0))==6,"Off releases destination");
    }

    private static void simultaneous(NoutCorpus field) {
        GestureEngine b=new GestureEngine();b.setSynth(true,0);b.synth.corpus=field;
        b.synth.geometry.update(b.synth);
        GestureEngine.Lane lane=b.lanes[0];
        float x=b.synth.geometry.siteX[0],y=b.synth.geometry.siteY[0];
        int other=b.synth.geometry.neighbor[0];
        float dx=b.synth.geometry.siteX[other]-x, dy=b.synth.geometry.siteY[other]-y;
        NoutSamplePatch p=three(Engine.SAMPLE).with(FILTER_CUTOFF,750);
        b.begin(lane,3,false,100,x,y,.5f);
        for(int tick=0;tick<=30;tick++) {
            long now=100+10*tick;
            b.move(lane,now,x+dx*tick*.012f,y+dy*tick*.012f,.5f);
            playing(b,lane,p,now);
        }
        NoutSamplePatch result=playing(b,lane,p,400);
        check(result.value(PITCH)>0 && result.value(FILTER_CUTOFF)>750 && result.value(POSITION)>0,
                "speed, edge and dwell arrive together");
        check(result.pathPitch() && result.glidePitch && Math.abs(Math.log(result.ratio)/Math.log(2)*12-result.value(PITCH))<.0001,
                "simultaneous tonal and non-pitch routes preserve glide");
        check(result==playing(b,lane,p,400),"three-route target cache");
        // The third parameter may also be driven by a control clip. Its fractional base survives other routes.
        float[] automation=new float[PARAMETERS];
        for(int i=0;i<PARAMETERS;i++) automation[i]=p.values[i];
        automation[POSITION]=20.25f; automation[AMP_ATTACK]=22.75f;
        NoutSamplePatch clip=p.forPlayback(automation,false,null);
        result=playing(b,lane,clip,400);
        check(result.value(POSITION)>20.25f && result.value(AMP_ATTACK)==22.75f,"fractional clip base and unrelated control");
        NoutSamplePatch clash=clip.with(PATH_DEST_3,0);
        result=playing(b,lane,clash,400);
        check(result.value(POSITION)==clash.value(POSITION) && result.value(PITCH)>0,"conflicting automated destination suspended");
        lane.keyNote=RoutSynth.FIRST_CELL;
        playing(b,lane,p,500);
        result=playing(b,lane,p,1500);
        check(result.value(POSITION)>0 && !result.pathPitch() && result.value(FILTER_CUTOFF)==750,
                "held key keeps only dwell");
        lane.gate=false;
        check(playing(b,lane,p,1600)==p,"all three release");
    }

    private static void persistence() throws Exception {
        GestureEngine bank=new GestureEngine();bank.setSynth(true,0);
        for(Engine e:new Engine[]{Engine.GRAINS,Engine.SPALL,Engine.LF_SYNTH})
            bank.synth.setSamplePatch(4,defaults(e).with(PATH_INPUT,2).with(PATH_DEST,1).with(PATH_DEPTH,-60));
        int key=4*NoutParameterClip.STRIDE+PATH_DEPTH;
        bank.synth.clips.current().record(key,64,-60,75,true);
        GestureScenes.Scene scene=new GestureScenes.Scene(bank.snapshot(),40,bank.snapshotGroupMotions(),bank.snapshotGroupBlends(),null,bank.synth);
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        GestureScenes.write(new DataOutputStream(data),scene);
        GestureScenes.Scene read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==66 && scene.sameEdit(read) && read.synth.clips.current().value(key,64,0)==75,"scene and control clip recall");
        for(NoutSamplePatch[] mode:read.synth.samplePatches) check(mode[4].values[PATH_DEPTH]==-60,"per-domain path sound");
        for(NoutSamplePatch[] mode:read.synth.samplePatches)
            check(mode[4].values[PATH_INPUT_2]==0 && mode[4].values[PATH_INPUT_3]==0,"v66 new rows disabled");
        int firstDest=4*NoutParameterClip.STRIDE+PATH_DEST;
        NoutParameterClip automation=bank.synth.clips.slots[1];
        automation.record(firstDest,80,0,2,true);
        scene=new GestureScenes.Scene(bank.snapshot(),40,bank.snapshotGroupMotions(),bank.snapshotGroupBlends(),null,bank.synth);
        data.reset();
        GestureScenes.write(new DataOutputStream(data),scene);
        read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==67 && read.synth.clips.slots[1].value(firstDest,80,0)==2,
                "automation of destination three alone requires the expanded format");
        automation.clear();
        bank.synth.setSamplePatch(4,defaults(Engine.GRAINS).with(PATH_INPUT,1).with(PATH_DEST,2));
        scene=new GestureScenes.Scene(bank.snapshot(),40,bank.snapshotGroupMotions(),bank.snapshotGroupBlends(),null,bank.synth);
        data.reset();
        GestureScenes.write(new DataOutputStream(data),scene);
        read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==67 && scene.sameEdit(read),"third destination on row one alone survives save and recall");
        for(Engine e:new Engine[]{Engine.GRAINS,Engine.SPALL,Engine.LF_SYNTH})
            bank.synth.setSamplePatch(4,three(e));
        int last=5*NoutParameterClip.STRIDE+PATH_DEST_3;
        bank.synth.clips.slots[2].record(last,40,2,0,true);
        scene=new GestureScenes.Scene(bank.snapshot(),40,bank.snapshotGroupMotions(),bank.snapshotGroupBlends(),null,bank.synth);
        data.reset();
        GestureScenes.write(new DataOutputStream(data),scene);
        read=GestureScenes.read(new DataInputStream(new ByteArrayInputStream(data.toByteArray())));
        check(data.toByteArray()[7]==67 && scene.sameEdit(read) && read.synth.clips.slots[2].value(last,40,2)==0,
                "three routes and last-path automation recall");
        for(NoutSamplePatch[] mode:read.synth.samplePatches) check(SlabPathArticulation.activeRows(mode[4])==7,"three domains retain routing");
    }

    public static void main(String[] args) throws Exception {
        SlabSynthAtlas.load(name -> new FileInputStream(new File(args[0],name)));
        NoutCorpus corpus=SlabFieldSpectrumTest.material();
        gestures(corpus);
        ownership();
        simultaneous(corpus);
        for(Engine e:TIME) audio(corpus,e);
        for(Engine e:SPECTRAL) audio(corpus,e);
        for(Engine e:GENERATED) audio(SlabSynthAtlas.field(),e);
        clipAndPath(corpus);
        persistence();
        System.out.println("PASS live and looped path articulation, weighted edges, held keys, three simultaneous exclusive routes and all 57 destinations, scene and clip recall");
    }
}
