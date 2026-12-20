package com.s3g.midixy;

import java.util.Arrays;
import static com.s3g.midixy.NoutSamplePatch.*;

/** Per-path motion routes, evaluated together on the control thread after clip playback. */
final class SlabPathArticulation {
    static final int ROWS=3;
    static final int[] CONTROLS_ON_PAGE={PATH_INPUT,PATH_DEST,PATH_DEPTH,
            PATH_INPUT_2,PATH_DEST_2,PATH_DEPTH_2,PATH_INPUT_3,PATH_DEST_3,PATH_DEPTH_3};
    static final int OFF=0, SPEED=1, EDGE_DISTANCE=2, DWELL=3;
    private static final int STEPS=128, CACHE_SIZE=64;
    private static final int[][] DESTINATIONS=new int[Engine.values().length][];
    static {
        DESTINATIONS[Engine.SAMPLE.ordinal()]=new int[]{PITCH,FILTER_CUTOFF,POSITION};
        DESTINATIONS[Engine.GRAINS.ordinal()]=new int[]{DENSITY,SPRAY,PAN};
        DESTINATIONS[Engine.WEAVE.ordinal()]=new int[]{PAN,PITCH,PITCH_SPRAY};
        DESTINATIONS[Engine.PULSAR.ordinal()]=new int[]{FORM,SKEW,PITCH};
        DESTINATIONS[Engine.MOTION.ordinal()]=new int[]{PITCH,FIELD,POSITION};
        DESTINATIONS[Engine.WAVESETS.ordinal()]=new int[]{REPEATS,CYCLES,PITCH};
        DESTINATIONS[Engine.STOCHASTIC.ordinal()]=new int[]{TIME_DEFORM,AMP_DEFORM,PITCH};
        DESTINATIONS[Engine.FORMANT.ordinal()]=new int[]{FORM_SHIFT,EPOCH_ROUGH,EPOCH_SUB};
        DESTINATIONS[Engine.STIPPLE.ordinal()]=new int[]{BLEED,CONTRAST,CLUMP};
        DESTINATIONS[Engine.ETCH.ordinal()]=new int[]{BEND,CHORD,HARMONIZE};
        DESTINATIONS[Engine.SPALL.ordinal()]=new int[]{BAND_WIDTH,EROSION,SPLINTERS};
        DESTINATIONS[Engine.SEAM.ordinal()]=new int[]{TOLERANCE,PAIR_PULL,COMPARE_DEPTH};
        DESTINATIONS[Engine.SHEAR.ordinal()]=new int[]{FAN_SPREAD,PIVOT,FAN_RESIDUAL};
        DESTINATIONS[Engine.DENDRITE.ordinal()]=new int[]{INTERVAL_SCALE,GROW_SPACING,FALLOFF};
        DESTINATIONS[Engine.ERRANT.ordinal()]=new int[]{MUTATION,LINE_DRIVE,CROSSWIRE};
        DESTINATIONS[Engine.WAVE_GEOMETRY.ordinal()]=new int[]{FOLD_DEPTH,GEO_EDGE,MESH};
        DESTINATIONS[Engine.LF_SYNTH.ordinal()]=new int[]{LF_TEAR,LF_COUPLE,LF_FOCUS};
        DESTINATIONS[Engine.FAULT.ordinal()]=new int[]{FAULT_DAMAGE,FAULT_FUZZ,FAULT_RECEIVER};
        DESTINATIONS[Engine.STACK.ordinal()]=new int[]{STACK_SAG,STACK_CONE,STACK_RETURN};
    }
    private NoutSamplePatch[] cache;
    private int[] cacheKeys;
    private final float[] effective=new float[ROWS];
    private NoutSamplePatch base;
    private NoutCorpus corpus;
    private Engine engine;
    private int activeInputs,cell,articulation,pathArticulation;
    private long time=-1,entered,cycle;
    private float x,y,speed,edge,dwell;

    static int destination(Engine engine,int choice) { return DESTINATIONS[engine.ordinal()][choice]; }
    static int input(int row) { return PATH_INPUT+3*row; }
    static boolean isDest(int id) { return id==PATH_DEST || id==PATH_DEST_2 || id==PATH_DEST_3; }
    static boolean selector(int id) { return id>=PATH_INPUT && id<=PATH_DEPTH_3 && (id-PATH_INPUT)%3!=2; }

    // The same ownership rule drives the chooser, live readouts and DSP, including clip automation.
    static int activeRows(NoutSamplePatch p) {
        int sources=0, destinations=0, rows=0;
        for(int r=0;r<ROWS;r++) {
            int i=input(r), source=p.values[i];
            if(source==OFF) continue;
            int s=1<<source, d=1<<p.values[i+1];
            if((sources&s)!=0 || (destinations&d)!=0) continue;
            sources|=s; destinations|=d; rows|=1<<r;
        }
        return rows;
    }

    private static boolean available(NoutSamplePatch p,int rows,int parameter,int value) {
        int row=(parameter-PATH_INPUT)/3, column=(parameter-PATH_INPUT)%3;
        for(int r=0;r<row;r++)
            if((rows&(1<<r))!=0 && p.values[input(r)+column]==value) return false;
        return true;
    }

    static int[] choices(NoutSamplePatch p,int parameter) {
        int[] options=new int[CONTROLS[parameter].choices.length];
        int count=0, rows=activeRows(p);
        for(int value=0;value<options.length;value++)
            if(available(p,rows,parameter,value)) options[count++]=value;
        return Arrays.copyOf(options,count);
    }

    static NoutSamplePatch edit(NoutSamplePatch p,int parameter,int value) {
        if(!selector(parameter)) return p.with(parameter,value);
        if(!available(p,activeRows(p),parameter,value)) return p;
        int row=(parameter-PATH_INPUT)/3, i=input(row);
        NoutSamplePatch next=p.with(parameter,value);
        // Turning on a prepared row can find its previous destination already occupied.
        if(parameter==i && value!=OFF && !available(p,activeRows(p),i+1,p.values[i+1]))
            next=next.with(i+1,choices(p,i+1)[0]);
        int rows=activeRows(next);
        for(int r=row+1;r<ROWS;r++)
            if((rows&(1<<r))==0 && next.values[input(r)]!=OFF) next=next.with(input(r),OFF);
        return next;
    }

    void reset() {
        time=-1; activeInputs=0; corpus=null;
        if(base!=null) { Arrays.fill(cache,null); base=null; }
    }

    private void measure(GestureEngine bank,GestureEngine.Lane lane,int nextCell,Engine nextEngine,long now,int inputs) {
        RoutSynth synth=bank.synth;
        boolean fresh=time<0 || corpus!=synth.field() || engine!=nextEngine || now<time
                || pathArticulation!=lane.pathArticulation || articulation!=lane.articulation();
        long dt=fresh ? 0 : now-time;
        float nx=lane.current.x,ny=lane.current.y;
        float slew=dt>0 ? (float)-Math.expm1(-dt/45.0) : 0;
        if((inputs&(1<<SPEED))!=0) {
            if(fresh || (activeInputs&(1<<SPEED))==0 || dt>200 || cycle!=lane.pathCycle) speed=0;
            else if(dt>0) {
                float dx=(nx-x)*synth.aspect,dy=ny-y;
                float raw=Math.min(1,(float)Math.sqrt(dx*dx+dy*dy)*1000/dt);
                speed+=(raw-speed)*slew;
            }
        }
        if((inputs&(1<<EDGE_DISTANCE))!=0) {
            synth.geometry.updateSites(synth);
            float raw=synth.geometry.edgeAmount(nextCell,nx,ny);
            if(fresh || (activeInputs&(1<<EDGE_DISTANCE))==0 || dt>200) edge=raw;
            else edge+=(raw-edge)*slew;
        }
        if((inputs&(1<<DWELL))!=0) {
            if(fresh || (activeInputs&(1<<DWELL))==0 || cell!=nextCell) entered=now;
            dwell=Math.min(1,(now-entered)/1000f);
        }
        if(fresh || dt>0) { x=nx; y=ny; time=now; }
        activeInputs=inputs; corpus=synth.field(); engine=nextEngine; cell=nextCell;
        cycle=lane.pathCycle; pathArticulation=lane.pathArticulation; articulation=lane.articulation();
    }

    NoutSamplePatch apply(GestureEngine bank,GestureEngine.Lane lane,int nextCell,NoutSamplePatch patch,long now) {
        int rows=activeRows(patch), inputs=0;
        if(rows!=0 && lane.gate && nextCell>=0 && bank.synth.field()!=null && bank.synth.field().populated(nextCell)) {
            boolean draw=bank.drawsMaterial(lane);
            for(int r=0;r<ROWS;r++) {
                int i=input(r),source=patch.values[i];
                if((rows&(1<<r))!=0 && patch.value(i+2)!=0 && (draw || source==DWELL)) inputs|=1<<source;
                else rows&=~(1<<r);
            }
        }
        if(inputs==0) { reset(); return patch; }
        measure(bank,lane,nextCell,patch.engine,now,inputs);
        int[] ids=DESTINATIONS[patch.engine.ordinal()];
        int key=0;
        boolean pitchMapped=false;
        for(int r=0;r<ROWS;r++) if((rows&(1<<r))!=0) {
            int i=input(r),source=patch.values[i];
            int step=Math.round(STEPS*(source==SPEED ? speed : source==EDGE_DISTANCE ? edge : dwell));
            boolean pitch=ids[patch.values[i+1]]==PITCH;
            pitchMapped|=pitch;
            if(step!=0 || pitch) key|=(step+1)<<(8*r);
        }
        if(key==0) return patch;
        // A bounded cache handles recurring combinations without a three-dimensional table.
        int slot=(key*0x9e3779b9) >>> (32-Integer.numberOfTrailingZeros(CACHE_SIZE));
        if(base!=patch) {
            if(cache==null) { cache=new NoutSamplePatch[CACHE_SIZE]; cacheKeys=new int[CACHE_SIZE]; }
            else Arrays.fill(cache,null);
            base=patch;
        } else if(cache[slot]!=null && cacheKeys[slot]==key) return cache[slot];
        for(int d=0;d<ROWS;d++) effective[d]=patch.value(ids[d]);
        for(int r=0;r<ROWS;r++) {
            int step=((key >>> (8*r)) & 255)-1;
            if(step<=0) continue;
            int i=input(r),d=patch.values[i+1],id=ids[d];
            float from=effective[d],depth=patch.value(i+2);
            float toward=depth<0 ? CONTROLS[id].min : NoutEnginePages.sliderMax(engine,id);
            float t=step*(Math.abs(depth)/(100f*STEPS));
            effective[d]=from+(toward-from)*t;
            if((id==FILTER_CUTOFF || id==PIVOT || id==FORM) && t<1)
                effective[d]=(float)(from*Math.pow(toward/from,t));
        }
        cacheKeys[slot]=key;
        return cache[slot]=new NoutSamplePatch(patch,ids,effective,pitchMapped);
    }
}
