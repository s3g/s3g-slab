package com.s3g.midixy;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static com.s3g.midixy.NoutSamplePatch.*;

/** Immutable, measured captures. Publish the measured factory sources together for all paths. */
final class SlabSynthAtlas {
    static final int FAMILIES=16, VARIANTS=8, FRAMES=12288;
    private static volatile SlabSynthAtlas[] loaded;
    final NoutCorpus units;
    private static final int[] SOURCE_NOTES = {32,39,44,46,48,51,53,55,56,58,60,63,65,67,70,72};
    private static final double[] SEMITONES = new double[255];
    static {
        for (int i=0;i<SEMITONES.length;i++) SEMITONES[i]=Math.pow(2,(i-127)/12.0);
    }
    private final int sourceTranspose, sourceControl;
    // [first source choice][second choice][home family] stores only matching families.
    private final int[][][][] matches;
    double tuning(int note,int family) {
        return note<0 ? 1 : SEMITONES[127+note-(SOURCE_NOTES[family]+sourceTranspose)];
    }
    private final int[] fieldSlots = new int[2*FAMILIES];
    static int fieldSlot(int cell) { return loaded[Engine.ERRANT.ordinal()].fieldSlots[cell]; }

    private final int[] fieldOrder = new int[FAMILIES];
    final int[][] nearest = new int[FAMILIES][FAMILIES];

    private SlabSynthAtlas(Engine engine,InputStream stream) throws IOException {
        sourceTranspose=engine==Engine.FAULT ? -12 : 0;
        sourceControl=engine.sourceControl;
        matches=new int[CONTROLS[sourceControl].choices.length][CONTROLS[sourceControl+1].choices.length][FAMILIES][];
        int count=FAMILIES*VARIANTS;
        int[] lengths=new int[count], anchors=new int[2*FAMILIES];
        Arrays.fill(lengths,FRAMES);
        for (int c=0;c<anchors.length;c++) anchors[c]=(c%FAMILIES)*VARIANTS + c/FAMILIES;
        short[] pcm=new short[2*count*FRAMES];
        byte[] bytes=new byte[32768];
        java.nio.ShortBuffer samples=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        DataInputStream in=new DataInputStream(stream);
        for(int pos=0;pos<pcm.length;pos+=samples.capacity()) {
            int n=Math.min(samples.capacity(),pcm.length-pos);
            in.readFully(bytes,0,2*n); samples.position(0); samples.get(pcm,pos,n);
        }
        if(in.read()!=-1) throw new IOException("Unexpected synthesizer atlas length");
        units=NoutTransform.assemble(pcm,lengths,anchors,false,false,ignored -> {});
        for(int c=0;c<FAMILIES;c++) {
            int seen=0, index=0;
            for(int rank=0;rank<count;rank++) {
                int family=units.neighbor(c,rank)/VARIANTS;
                if((seen & 1<<family)==0) {
                    nearest[c][index++]=family;
                    seen |= 1<<family;
                }
            }
        }
    }
    private void readFamilies(InputStream stream) throws IOException {
        int[] first=new int[FAMILIES],second=new int[FAMILIES];
        DataInputStream in=new DataInputStream(stream);
        for(int i=0;i<FAMILIES;i++) {
            first[i]=in.readUnsignedByte(); second[i]=in.readUnsignedByte();
            if(first[i]<1 || first[i]>=matches.length || second[i]<1 || second[i]>=matches[0].length)
                throw new IOException("Invalid synth source family");
        }
        if(in.read()!=-1) throw new IOException("Unexpected synth family data");
        int[] list=new int[FAMILIES];
        for(int a=0;a<matches.length;a++) for(int b=0;b<matches[a].length;b++) {
            if(a==0 && b==0) continue;
            for(int home=0;home<FAMILIES;home++) {
                int count=0;
                if((a==0 || first[home]==a) && (b==0 || second[home]==b)) list[count++]=home;
                for(int f:nearest[home]) if(f!=home && (a==0 || first[f]==a) && (b==0 || second[f]==b))
                    list[count++]=f;
                if(count==0) throw new IOException("Empty synth source group");
                matches[a][b][home]=Arrays.copyOf(list,count);
            }
        }
    }

    interface Sources { InputStream open(String filename) throws IOException; }

    static synchronized void load(Sources sources) throws IOException {
        if (loaded!=null) return;
        SlabSynthAtlas[] atlases=new SlabSynthAtlas[Engine.values().length];
        for(Engine engine:GENERATED) {
            try(InputStream stream=sources.open(engine.sourceFile)) {
                SlabSynthAtlas atlas=new SlabSynthAtlas(engine,stream);
                try(InputStream families=sources.open(engine.sourceFile+".families")) {
                    atlas.readFamilies(families);
                }
                atlases[engine.ordinal()]=atlas;
            }
        }
        // Keep the original Errant/Geometry plate order in existing scenes and paths.
        SlabSynthAtlas e=atlases[Engine.ERRANT.ordinal()], g=atlases[Engine.WAVE_GEOMETRY.ordinal()];
        int current=0, used=0;
        for(int i=0;i<FAMILIES;i++) {
            e.fieldOrder[i]=current;
            used |= 1<<current;
            int best=Integer.MAX_VALUE, next=0;
            for(int f=0;f<FAMILIES;f++) if((used & 1<<f)==0) {
                int cost=e.rank(current,f)+g.rank(current,f);
                if(cost<best) { best=cost; next=f; }
            }
            current=next;
        }
        for (int slot=0;slot<2*FAMILIES;slot++) {
            int cell=slot<FAMILIES ? e.fieldOrder[slot] : e.fieldOrder[2*FAMILIES-1-slot]+FAMILIES;
            e.fieldSlots[cell]=slot;
        }
        loaded=atlases;
    }
    private int rank(int from,int to) {
        for(int rank=0;rank<FAMILIES;rank++) if(nearest[from][rank]==to) return rank;
        return FAMILIES;
    }
    static int fieldCell(int slot) {
        int[] order=loaded[Engine.ERRANT.ordinal()].fieldOrder;
        return slot<FAMILIES ? order[slot] : order[2*FAMILIES-1-slot]+FAMILIES;
    }
    static SlabSynthAtlas forEngine(Engine e) {
        SlabSynthAtlas[] atlases=loaded;
        return atlases==null ? null : atlases[e.ordinal()];
    }
    static NoutCorpus field() {
        SlabSynthAtlas atlas=forEngine(Engine.ERRANT);
        return atlas==null ? null : atlas.units;
    }
    // Tetrahedral interpolation of three native DSP axes needs at most four simultaneous readers.
    static final class Blend {
        final int[] variant=new int[4];
        final float[] weight=new float[4];
        void set(NoutSamplePatch p) {
            int first=p.engine.firstAxis;
            float a=p.value(first)*.01f,b=p.value(first+1)*.01f,c=p.value(first+2)*.01f;
            if(p.engine==Engine.LF_SYNTH) c*=c;
            int i=1,j=2,k=4;
            if(a<b) { float t=a;a=b;b=t; int bit=i;i=j;j=bit; }
            if(b<c) { float t=b;b=c;c=t; int bit=j;j=k;k=bit; }
            if(a<b) { float t=a;a=b;b=t; int bit=i;i=j;j=bit; }
            variant[0]=0; variant[1]=i; variant[2]=i|j; variant[3]=7;
            weight[0]=1-a; weight[1]=a-b; weight[2]=b-c; weight[3]=c;
        }
    }

    int family(NoutCorpus field, int cell, NoutSamplePatch patch, float pressure, int event) {
        int home=home(field,cell);
        int[] allowed=matches[patch.values[sourceControl]][patch.values[sourceControl+1]][home];
        if(event==0 || patch.values[HOLD_FAMILY]!=0) return allowed==null ? home : allowed[0];
        int[] relatives=allowed==null ? nearest[home] : allowed;
        int span=Math.round((relatives.length-1)*patch.value(FAMILY_REACH)*.01f*(.25f+.75f*pressure));
        int value=(patch.values[SEED]+1)*16777619 ^ cell*8191 ^ event*0x9e3779b9;
        value=(value^(value>>>16))*0x45d9f3b;
        return relatives[(value>>>1)%(span+1)];
    }

    static float entry(NoutCorpus field,int cell,NoutSamplePatch patch) {
        float position=patch.value(ENTRY)*.01f;
        return field==field() && cell>=FAMILIES ? .25f+.75f*position : position;
    }

    static final int REST=-2;
    NoutCorpus print(NoutCorpus field,NoutSamplePatch patch) throws IOException {
        return print(field,patch,null);
    }
    NoutCorpus print(NoutCorpus field,NoutSamplePatch patch,int[] pitches) throws IOException {
        // One full blended source unit per occupied plate, keeping the field's rest map.
        int occupied=0;
        for(int c=0;c<field.cells;c++) if(field.populated(c) && (pitches==null || pitches[c]!=REST)) occupied++;
        if(occupied==0) throw new IOException("No playable plates to print");
        int[] lengths=new int[occupied], map=new int[field.cells];
        Arrays.fill(lengths,FRAMES); Arrays.fill(map,-1);
        short[] pcm=new short[2*FRAMES*lengths.length];
        Blend blend=new Blend();
        blend.set(patch);
        SlabSampleReader reader=new SlabSampleReader();
        SlabSynthShape shaper=new SlabSynthShape(NoutCorpus.RATE);
        int stored=0;
        for(int cell=0;cell<map.length;cell++) {
            if(!field.populated(cell) || (pitches!=null && pitches[cell]==REST)) continue;
            map[cell]=stored++;
            int family=family(field,cell,patch,0,0);
            double position=Math.round(entry(field,cell,patch)*(FRAMES-1));
            double speed=tuning(pitches==null ? -1 : pitches[cell],family)*patch.ratio;
            shaper.reset();
            shaper.prepare(patch);
            for(int i=0;i<FRAMES;i++) {

                float l=0,r=0;
                for(int v=0;v<4;v++) {
                    if(blend.weight[v]<=.00001f) continue;
                    reader.read(units.pcm,units.start(family*VARIANTS+blend.variant[v]),FRAMES,position,speed,true);
                    l+=reader.left*blend.weight[v]; r+=reader.right*blend.weight[v];
                }
                position=(position+speed)%FRAMES;
                if(shaper.active()) {
                    shaper.apply(l/32768f,r/32768f);
                    l=32768*shaper.left; r=32768*shaper.right;
                }
                int dst=2*(map[cell]*FRAMES+i);
                float edge=Math.min(1,Math.min(i,FRAMES-1-i)/48f);
                pcm[dst]=(short)Math.round(Math.max(-32768,Math.min(32767,l*edge)));
                pcm[dst+1]=(short)Math.round(Math.max(-32768,Math.min(32767,r*edge)));
            }
        }
        return NoutTransform.assemble(pcm,lengths,map,field.legacy,field.fixedEdgeRests,ignored->{});
    }

    int home(NoutCorpus field,int cell) {
        if (field==field()) return cell % FAMILIES;
        float brightness=field.trait(cell,0), noise=field.trait(cell,1), energy=field.trait(cell,2);
        float best=Float.MAX_VALUE;
        int home=0;
        for(int f=0;f<FAMILIES;f++) {
            float b=units.trait(f,0)-brightness, n=units.trait(f,1)-noise, e=units.trait(f,2)-energy;
            float distance=b*b+n*n+.35f*e*e;
            if(distance<best) { best=distance; home=f; }
        }
        return home;
    }
}
