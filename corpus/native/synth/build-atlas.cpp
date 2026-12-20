// Factory source recordings for SLAB. This tool runs on the build host.
#include "upstream/s3g_processor_errant.h"
#include "upstream/s3g_wave_geometry_processor.h"
#include "upstream/s3g_low_frequency_synth.h"
#include "upstream/s3g_psd_raw_field.h"
#include "upstream/s3g_processor_stack.h"
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>

namespace {
constexpr int rate = 48000, frames = 12288, families = 16, variants = 8;
constexpr double tau = 6.283185307179586;
using Stereo = std::vector<std::array<float, 2>>;
constexpr int notes[families] = {32,39,44,46,48,51,53,55,56,58,60,63,65,67,70,72};

// Save the native settings used for each family beside its PCM. Zero is reserved for Any in the editor.
struct FamilySettings { uint8_t first,second; };

Stereo errant(s3g::ProcessorErrant& engine, int family, int variant, FamilySettings& source) {
    s3g::ProcessorErrantParams p;
    p.seed = 211 + family * 773;
    p.mode = family % 3 == 0 ? s3g::ErrantMode::Cell : s3g::ErrantMode::Phrase;
    p.ancestry = variant & 1 ? .96f : .04f;
    p.mutation = variant & 2 ? .94f : .06f;
    p.coherence = .92f - .64f * p.mutation;
    p.crosswire = variant & 4 ? .91f : .03f;
    p.material = .17f + .65f * (family % 5) / 4;
    source.first=p.mode==s3g::ErrantMode::Cell ? 1 : 2;
    source.second=p.material<.45f ? 1 : 2;
    p.span = .24f + .45f * p.ancestry;
    p.sub = .72f - .42f * p.crosswire;
    engine.setParams(p);
    engine.reset();
    // Give the archive real parents. Every corner starts with the same note history.
    for (int interval : {-7, 5}) {
        engine.noteOn(notes[family] + interval,.78f);
        for (int i = 0; i < frames; ++i) {
            if (i == frames * 3 / 4) engine.noteOff(notes[family] + interval);
            float l, r;
            engine.processFrame(l,r);
        }
    }
    engine.noteOn(notes[family], .92f);
    Stereo out(frames);
    for (auto& sample : out) engine.processFrame(sample[0],sample[1]);
    return out;
}

Stereo geometry(s3g::WaveGeometryProcessor& engine, int family, int variant, FamilySettings& source) {
    s3g::WaveGeometrySettings settings;
    settings.base.fold = variant & 2 ? .88f : .08f;
    settings.base.drive = .12f + .45f * settings.base.fold;
    settings.base.mix = .94f;
    settings.mesh.coupling = variant & 4 ? .91f : .08f;
    settings.mesh.decay = .25f + .6f * settings.mesh.coupling;
    settings.mesh.tension = .2f + .64f * (family % 7) / 6;
    settings.mesh.damping = .25f + .48f * (family % 5) / 4;
    source.first=settings.mesh.tension<.4f ? 1 : settings.mesh.tension<.70f ? 2 : 3;
    source.second=settings.mesh.damping<.55f ? 1 : 2;
    settings.topology.amount = .72;
    settings.topology.twist = (family % 5 - 2) * .27;
    settings.topology.jitter = .17;
    engine.reset();
    engine.setTopology(settings.topology);
    engine.setMeshParams(settings.mesh);
    for (int ch=0; ch<8; ++ch)
        engine.setLaneParams(ch,s3g::waveGeometryLaneParams(settings,ch,8));
    constexpr int block = 128;
    float input[8][block]{}, output[8][block]{};
    const float* ins[8];
    float* outs[8];
    for (int ch=0; ch<8; ++ch) { ins[ch]=input[ch]; outs[ch]=output[ch]; }
    double hz = 440 * std::exp2((notes[family]-69)/12.);
    Stereo out(frames);
    for (int pos=0; pos<frames; pos+=block) {
        for (int i=0; i<block; ++i) {
            int t=pos+i;
            double phase=tau*t*hz/rate;
            double tone=.55*std::sin(phase) * std::exp(-t/(rate*.48));
            double strike=(t < 24 ? .7*std::sin(tau*(t+.5)/48.) : 0)
                + .42*std::tanh(3.*std::sin(phase)) * std::exp(-t/(rate*.035));
            float excite=static_cast<float>(variant & 1 ? strike : tone);
            input[family%8][i]=excite;
            input[(family+3)%8][i]=excite*.38f;
        }
        engine.process(ins,8,outs,8,block);
        for(int i=0;i<block;++i) for(int ch=0;ch<8;++ch) {
            // Equal-power stereo projection keeps every mesh node audible.
            double az=tau*(ch-family%8)/8. + .35;
            float pan=static_cast<float>(.5+.45*std::sin(az));
            out[pos+i][0] += output[ch][i]*std::sqrt(1-pan);
            out[pos+i][1] += output[ch][i]*std::sqrt(pan);
        }
    }
    return out;
}

Stereo lfSynth(s3g::LowFrequencySynth& engine, int family, int variant, FamilySettings& source) {
    s3g::LowFrequencySynthParams p;
    bool loaded=variant&1, coupled=variant&2, torn=variant&4;
    p.loading=loaded ? .96f : .12f;
    p.body=loaded ? .94f : .36f;
    p.fundamental=loaded ? .82f : .98f;
    p.coupling=coupled ? .88f : .08f;
    p.upperModeLevel=coupled ? .80f : .12f;
    p.excitationPosition=.08f+.75f*(family%7)/6;
    p.damping=.15f+.4f*(family%5)/4;
    source.first=p.excitationPosition<.3f ? 1 : p.excitationPosition<.68f ? 2 : 3;
    source.second=p.damping<.40f ? 1 : 2;
    p.valvePreamp=torn ? .20f : 0;
    p.membraneDrive=torn ? .66f : 0;
    p.processedMix=torn ? .65f : 0;
    p.outputGainDb=-14;
    p.filterCutoffHz=1700+180*(family%6);
    p.glideMs=0;
    engine.setParams(p); engine.reset(); engine.noteOn(notes[family],.66f);
    Stereo audio(frames);
    for(auto& s:audio) engine.processFrame(s[0],s[1]);
    return audio;
}

Stereo fault(s3g::PsdRawField& engine, int family, int variant, FamilySettings& source) {
    s3g::PsdRawFieldParams p;
    p.seed=8273u+977u*family;
    p.codecMode=family%3==0 ? s3g::PsdRawFieldCodecMode::Adpcm
        : family%3==1 ? s3g::PsdRawFieldCodecMode::Cvsd : s3g::PsdRawFieldCodecMode::MuLaw;
    p.scanRate=variant&1 ? .72f : .25f;
    p.geometry=.32f+.42f*(family%5)/4;
    p.texture=.28f+.58f*(family%7)/6;
    source.first=1+family%3;
    source.second=p.geometry<.55f ? 1 : 2;
    p.codecDamage=variant&2 ? .88f : .02f;
    p.bitDepth=variant&2 ? 4 : 12;
    p.chaos=variant&2 ? .80f : .16f;
    p.bassReceiver=s3g::PsdRawFieldBassReceiver::Demod;
    p.bassBody=variant&4 ? .94f : .20f;
    p.bassTrace=variant&4 ? .22f : .89f;
    p.bassPunch=.45f;
    p.bassPitchTracking=s3g::PsdRawFieldPitchTracking::BodyAndScan;
    p.bassOctave=s3g::PsdRawFieldBassOctave::MinusOne;
    p.drive=.22f; p.shred=.15f;
    engine.setParams(p); engine.setPitchRatio(std::exp2((notes[family]-60)/12.f));
    engine.reset(); engine.triggerBassExcite(.9f);
    Stereo audio(frames);
    constexpr int block=128;
    float left[block], right[block];
    float* pair[]={left,right};
    for(int pos=0;pos<frames;pos+=block) {
        engine.process(pair,2,block);
        for(int i=0;i<block;i++) audio[pos+i]={left[i],right[i]};
    }
    return audio;
}

Stereo stack(s3g::ProcessorStack& engine,int family,int variant, FamilySettings& source) {
    s3g::ProcessorStackParams p;
    p.mode=family%3==0 ? s3g::ProcessorStackMode::Power : family%3==1
        ? s3g::ProcessorStackMode::Hand : s3g::ProcessorStackMode::Lead;
    p.wire=variant&1 ? .92f : .12f;
    p.pick=variant&1 ? .88f : .24f;
    p.damping=variant&1 ? .18f : .70f;
    p.bite=variant&2 ? .82f : .12f;
    p.stack=variant&2 ? .86f : .22f;
    p.sag=variant&2 ? .66f : .18f;
    p.feedback=variant&4 ? .88f : .04f;
    p.proximity=variant&4 ? .92f : .14f;
    p.harmonic=.22f+.6f*(family%5)/4;
    source.first=1+static_cast<uint8_t>(p.mode);
    source.second=p.harmonic<.6f ? 1 : 2;
    p.pairAmount=.52f; p.pairLoose=.21f; p.pairSpread=.76f;
    p.glideMs=0;
    engine.setParams(p); engine.reset(); engine.noteOn(notes[family],.9f);
    Stereo audio(frames);
    for(auto& s:audio) engine.processFrame(s[0],s[1]);
    return audio;
}

void writeUnit(std::ostream& file, const Stereo& audio, bool bass) {
    float peak=0;
    double sumSquares=0;
    for(auto s:audio) for(float x:s) {
        if(!std::isfinite(x)) throw std::runtime_error("Non-finite source");
        peak=std::max(peak,std::abs(x));
        sumSquares+=x*static_cast<double>(x);
    }
    if (peak<.001f) throw std::runtime_error("Silent source");
    float gain=std::min(6.f,(bass ? .62f : .78f)/peak);
    if(bass) gain=std::min(gain,static_cast<float>(.33/std::sqrt(sumSquares/(2*audio.size()))));
    for(int i=0;i<frames;++i) {
        float edge=std::min(1.f,std::min((float)i,(float)(frames-1-i))/48);
        for(float x:audio[i]) {
            uint16_t sample=static_cast<int16_t>(std::lround(x*gain*edge*32767));
            file.put(static_cast<char>(sample & 255));
            file.put(static_cast<char>(sample >> 8));
        }
    }
}
template<class Engine, class Render>
void writeAtlas(const std::string& directory, const char* filename, Engine& engine, Render render, bool bass=false) {
    std::ofstream file(directory+"/"+filename,std::ios::binary);
    file.exceptions(std::ios::failbit | std::ios::badbit);
    std::ofstream settings(directory+"/"+filename+".families",std::ios::binary);
    settings.exceptions(std::ios::failbit | std::ios::badbit);
    for(int family=0;family<families;family++) {
        FamilySettings source{};
        for(int variant=0;variant<variants;variant++) writeUnit(file,render(engine,family,variant,source),bass);
        settings.put(static_cast<char>(source.first)); settings.put(static_cast<char>(source.second));
    }
}
}
int main(int argc,char** argv) {
    if(argc!=2) return 2;
    s3g::ProcessorErrant lineage;
    lineage.prepare(rate);
    writeAtlas(argv[1],"errant.pcm",lineage,errant);
    s3g::WaveGeometryProcessor mesh;
    mesh.prepare(rate,8,0,0,128);
    writeAtlas(argv[1],"geometry.pcm",mesh,geometry);
    s3g::LowFrequencySynth lf;
    lf.prepare(rate);
    writeAtlas(argv[1],"lf.pcm",lf,lfSynth,true);
    s3g::PsdRawField receiver;
    receiver.prepare(rate);
    writeAtlas(argv[1],"fault.pcm",receiver,fault);
    s3g::ProcessorStack rig;
    rig.prepare(rate);
    writeAtlas(argv[1],"stack.pcm",rig,stack);
}
