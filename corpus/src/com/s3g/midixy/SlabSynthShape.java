package com.s3g.midixy;

import static com.s3g.midixy.NoutSamplePatch.*;

/** Stereo adaptations of Errant's saturated ladder and the Wave Geometry lane shaper.
 * Each playing or releasing stream owns its filter and hold history. */
final class SlabSynthShape {
    private static final float[] MOTION=new float[1025];
    static {
        for(int i=0;i<MOTION.length;i++) MOTION[i]=(float)(.5-.5*Math.cos(2*Math.PI*i/1024));
    }
    private static final float[] TANH = new float[2049];
    static {
        for (int i=0;i<TANH.length;i++) TANH[i]=(float)Math.tanh(i/256.0);
    }
    private static float saturate(float x) {
        float at=Math.min(2047f,Math.abs(x)*256);
        int i=(int)at;
        return Math.copySign(TANH[i]+(at-i)*(TANH[i+1]-TANH[i]),x);
    }

    private static final class Channel {
        float a,b,c,d,previous,held,dc;
        float receiverLow,distortedLow,excitation;
        float bassFuzz(float input,float fuzz,float metal,float split) {
            receiverLow+=split*(input-receiverLow);
            float upper=input-receiverLow;
            float next=upper*(1+1.85f*metal)+receiverLow*(.42f-.32f*metal);
            float drive=1+34*fuzz*fuzz, bias=.11f*(1-metal);
            float shaped=.5f*(fuzzShape(next,drive,bias,metal)+fuzzShape(.5f*(next+excitation),drive,bias,metal));
            excitation=next;
            distortedLow+=split*(shaped-distortedLow);
            return input+fuzz*((shaped-distortedLow)*(1-.32f*fuzz)-upper);
        }
        private static float fuzzShape(float x,float drive,float bias,float metal) {
            float asym=saturate((x+bias)*drive)-saturate(bias*drive);
            float sym=saturate(saturate(x*drive)*(1+5*metal));
            return asym+metal*(sym-asym);
        }
        void reset() { a=b=c=d=previous=held=dc=receiverLow=distortedLow=excitation=0; }
        float ladder(float x,float k,float resonance,float drive) {
            float input=saturate((x*(1+drive*7)-d*resonance*3.72f)*(.82f+drive*.48f));
            a+=k*(input-a);
            b+=k*(saturate(a*1.12f)-b);
            c+=k*(saturate(b*1.10f)-c);
            d+=k*(saturate(c*1.08f)-d);
            return d*(1+resonance*.44f);
        }
        float facet(float x,float hold,float edge,float rectify,float bits,boolean sample,float dcRate) {
            float delta=x-previous;
            previous=x;
            if (sample) held=x;
            float y=x+(held-x)*hold+delta*edge*(.5f+5*edge);
            float rect=(Math.abs(y)-y)*rectify;
            dc+=dcRate*(rect-dc);
            y+=rect-dc;
            if (bits>0) {
                // Logarithmic travel makes the low-resolution end useful on a touch slider.
                float levels=bitLevels[Math.min(100,Math.round(bits*100))];
                float quantized=Math.round(y*levels)/levels;
                y+=bits*(quantized-y);
            }
            float excess=Math.abs(y)-.9f;
            return excess<=0 ? y : Math.copySign(.9f+.1f*excess/(.1f+excess),y);
        }
    }
    private static final float[] bitLevels=new float[101];
    static {
        for(int i=0;i<=100;i++) bitLevels[i]=Math.round(65536*Math.pow(12.0/65536,i*.01));
    }
    private final Channel l=new Channel(), r=new Channel();
    private final float slew, dcRate;
    private final int rate;
    private NoutSamplePatch last;
    private boolean fresh=true, neutral, processing;
    private float a,b,c,d,wet,ta,tb,tc,td,tw;
    private float color,targetColor,lowL,lowR,colorRate;
    private final float focusRate,acRate,airRate,sagAttack,sagRelease;
    private float amount,character,targetAmount,targetCharacter;
    private float motionPhase,railEnvelope;
    private int holdCountdown;
    float left,right;

    SlabSynthShape(int rate) {
        this.rate=rate;
        sagAttack=(float)-Math.expm1(-1.0/(rate*.008));
        sagRelease=(float)-Math.expm1(-1.0/(rate*.095));
        focusRate=pole(240,rate); acRate=pole(720,rate); airRate=pole(2200,rate);
        slew=(float)-Math.expm1(-1.0/(rate*.004));
        dcRate=(float)-Math.expm1(-2*Math.PI*12/rate);
    }
    private static float pole(int hz,int rate) {
        return (float)-Math.expm1(-2*Math.PI*hz/rate);
    }
    void reset() {
        motionPhase=railEnvelope=amount=character=targetAmount=targetCharacter=0;
        lowL=lowR=color=targetColor=0;
        l.reset(); r.reset(); last=null; fresh=true; holdCountdown=0; processing=false;
    }
    void prepare(NoutSamplePatch patch) {
        if(last==patch) return;
        last=patch;
        colorRate=0; targetColor=targetAmount=targetCharacter=0;
        switch(patch.engine) {
            case LF_SYNTH:
                colorRate=focusRate; targetColor=.01f*patch.value(LF_FOCUS);
                targetAmount=.01f*patch.value(LF_MOTION_DEPTH);
                targetCharacter=.01f*patch.value(LF_MOTION_RATE)/rate;
                break;
            case FAULT:
                colorRate=acRate; targetColor=.01f*patch.value(FAULT_AC);
                targetAmount=.01f*patch.value(FAULT_FUZZ); targetCharacter=.01f*patch.value(FAULT_METAL);
                break;
            case STACK:
                colorRate=airRate; targetColor=.01f*patch.value(STACK_AIR);
                targetAmount=.01f*patch.value(STACK_SAG); targetCharacter=.01f*patch.value(STACK_CONE);
                break;
            default: break;
        }
        if(patch.engine.ladder) {
            float tone=patch.value(LINE_TONE)*.01f;
            tb=patch.value(LINE_RESONANCE)*.0096f;
            tc=patch.value(LINE_DRIVE)*.01f;
            td=patch.value(LINE_WIDTH)*.01f;
            double cutoff=Math.min(rate*.42,45*Math.pow(220,tone));
            ta=(float)Math.min(.86,-Math.expm1(-2*Math.PI*1.52*cutoff/rate));
            tw=Math.min(1,(1-tone)*8+tb*2);
            neutral=tw==0 && tc==0 && td==1;
        } else {
            ta=patch.value(GEO_HOLD)*.01f; tb=patch.value(GEO_EDGE)*.01f;
            tc=patch.value(GEO_RECTIFY)*.01f; td=patch.value(GEO_BITS)*.01f;
            tw=0; neutral=ta==0 && tb==0 && tc==0 && td==0;
        }
        neutral=neutral && targetColor==0 && targetAmount==0 && (patch.engine!=Engine.STACK || targetCharacter==0);
        if(fresh) { amount=targetAmount; character=targetCharacter; color=targetColor; a=ta;b=tb;c=tc;d=td;wet=tw;processing=!neutral;fresh=false; }
        if(!neutral) processing=true;
    }
    boolean active() { return processing; }
    void apply(float x,float y) {
        a+=slew*(ta-a); b+=slew*(tb-b); c+=slew*(tc-c); d+=slew*(td-d); wet+=slew*(tw-wet);
        if(last.engine.ladder) {
            float mid=(x+y)*.5f, side=(x-y)*.5f*d;
            x=mid+side; y=mid-side;
            float fl=l.ladder(x,a,b,c), fr=r.ladder(y,a,b,c);
            x+=wet*(fl-x); y+=wet*(fr-y);
            if(c>0) {
                float drive=1+c*1.6f, norm=1/saturate(drive);
                x+=c*(saturate(x*drive)*norm-x);
                y+=c*(saturate(y*drive)*norm-y);
            }
        } else {
            boolean sample=holdCountdown<=0 || a<.001f;
            if(sample) holdCountdown=(int)(a*a*95); else holdCountdown--;
            x=l.facet(x,a,b,c,d,sample,dcRate);
            y=r.facet(y,a,b,c,d,sample,dcRate);
        }
        if(colorRate!=0) {
            color+=slew*(targetColor-color);
            amount+=slew*(targetAmount-amount);
            character+=slew*(targetCharacter-character);
            lowL+=colorRate*(x-lowL); lowR+=colorRate*(y-lowR);
            switch(last.engine) {
                case LF_SYNTH:
                    float lowSide=.5f*(lowL-lowR)*color;
                    x-=lowSide+.35f*color*(x-lowL); y+=lowSide-.35f*color*(y-lowR);
                    if(amount>.00001f) {
                        float phase=motionPhase*1024;
                        int index=(int)phase;
                        float pulse=MOTION[index]+(phase-index)*(MOTION[index+1]-MOTION[index]);
                        float gain=1-amount*(1-pulse);
                        x*=gain; y*=gain;
                        motionPhase+=character;
                        if(motionPhase>=1) motionPhase-=1;
                    }
                    break;
                case FAULT:
                    x-=lowL*color; y-=lowR*color;
                    if(amount>.00001f) {
                        x=l.bassFuzz(x,amount,character,focusRate); y=r.bassFuzz(y,amount,character,focusRate);
                    }
                    break;
                case STACK:
                    x+=.8f*color*(x-lowL); y+=.8f*color*(y-lowR);
                    float peak=Math.max(Math.abs(x),Math.abs(y));
                    railEnvelope+=(peak-railEnvelope)*(peak>railEnvelope ? sagAttack : sagRelease);
                    float rail=1/(1+3.4f*amount*railEnvelope);
                    // Cone breakup adds an upper branch to the linked supply rails.
                    float coneDrive=1+8*character*character;
                    x=rail*(x+.24f*character*(saturate((x-.34f*lowL)*coneDrive)-x));
                    y=rail*(y+.24f*character*(saturate((y-.34f*lowR)*coneDrive)-y));
                    break;
                default: break;
            }
        }
        left=x;right=y;
        if(neutral && Math.abs(ta-a)+Math.abs(tb-b)+Math.abs(tc-c)+Math.abs(td-d)+wet+color+amount+(last.engine==Engine.STACK ? character : 0)<.0001f
                && Math.abs(l.dc)+Math.abs(r.dc)<.0001f) {
            processing=false; l.reset(); r.reset(); holdCountdown=0;
        }
    }
}
