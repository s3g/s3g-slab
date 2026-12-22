# Third-party notices

s3g SLAB’s application code uses the [BSD 3-Clause License](LICENSE). The following components retain their own notices.

## FluCoMa and Eigen

SLAB uses FluCoMa’s MelBands, DCT and SpectralShape algorithms to describe sample fragments. These descriptors include MFCCs, spectral centroid and flatness. The vendored headers come from [FluCoMa Core, revision 2770434](https://github.com/flucoma/flucoma-core/tree/2770434b8e93acfa4fc798367ba67184fd8146c8). Copyright University of Huddersfield, all rights reserved. The project retains the upstream license and includes its full text in the APK. [FluCoMa BSD 3-Clause license](corpus/third_party/flucoma-core/LICENSE.md) · [Bundled notice](corpus/assets/licenses/flucoma-BSD-3-Clause.txt) · [Local adaptation](corpus/third_party/flucoma-core/THRU_ADAPTATIONS.md)

FluCoMa uses Eigen 3.4.0. SLAB builds with `EIGEN_MPL2_ONLY` and includes the MPL 2.0 text in the APK. Additional notices for individual Eigen files are retained with the vendored headers. [Eigen licensing](corpus/third_party/eigen/COPYING.README) · [MPL 2.0](corpus/third_party/eigen/COPYING.MPL2)

## Sound engines and performance controls

- The sample decoder, WAV cue reader, analysis, resynthesis, convolution and stochastic waveform processing adapt code from s3g Thru. The reverb, tape and rotary effects also adapt Thru DSP. [Thru source notice](corpus/native/thru/LICENSE) · [Bundled effects notice](corpus/assets/licenses/Thru-Reverb-LICENSE.txt)
- The SYNTH bank’s factory fragments are rendered from s3g-dsp’s Errant, Wave Geometry, Low Frequency Synth, Fault and Stack cores. [s3g-dsp notice included in the APK](corpus/assets/licenses/s3g-dsp-BSD-3-Clause.txt)
- Gesture transport, the interface, MIDI routing, scenes and mixing adapt s3g ROUT. Control Clips adapt s3g FIZR’s parameter recording and interpolation. Native voice adapters and preset data derive from s3g TRKR revision `5a3e8d8` and its s3g Thru cores at `f57f032`. [Application license](LICENSE) · [Native core notice](corpus/native/thru/LICENSE)

## Fonts and Android libraries

- IBM Plex Mono Regular and Medium are distributed under the SIL Open Font License 1.1. The manual also includes the license for its copy of IBM Plex Mono. [App font license](corpus/assets/fonts/OFL.txt) · [Manual font license](docs/assets/fonts/OFL.txt)
- The optional USB MIDI switch uses Shizuku API, provider, shared and AIDL 13.1.5. The APK includes their MIT license. [Shizuku notice](corpus/assets/licenses/Shizuku-API-LICENSE.txt)
- The native libraries link the Android NDK C++ runtime. The build includes the toolchain notice from NDK distributions that provide `NOTICE.toolchain`.
