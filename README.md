# NOTICE
This is a personal project. While I was involved in the architectural design of this project, it is true that large parts of the code are AI-generated (GPT) due to time constraints.

I have taken effort into making sure that all sources are cited, all example images are under CC0 license, the developer guide is helpful/accurate, etc., but I cannot vouch that there aren't missing attributions, unknown errors, or even mistakes/misattributions. It is use at your own risk, with no promises/statements/gurantees of anything from me. If anyone sees this and discovers an error/something they think should be fixed or changed, let me know! While this is not a perfect project, or my ideal one, I did put effort into this and I do care. Thanks for reading!

# Example Output
<p align="center">
  <img src="GlitchLabComparison.png" alt= "GlitchLab Example Image" />
</p>

# Glitch Lab

Build repeatable image and video effects in Java 21. Combine 15 effects, animate their settings, or rearrange a source image into a target portrait with a Voronoi morph. Use the interactive console or run the same recipe from Java.

[First render](#first-render) · [Console](#console) · [Java API](#java-api) · [Examples](#examples) · [Media credits](#media-credits) · [Mathematical attributions](#mathematical-attributions) · [License](#license) · [Developer guide](DEVELOPER_GUIDE.md)

## First render

Extract the ZIP into its own directory. The archive contains `pom.xml`, `input/` and `src/` at its root. Open that directory. Use a **JDK 21** installation and Maven. Check the JDK selected by Maven with `mvn -version`. The first build needs access to the Maven repositories for dependencies and plugins.

```sh
mvn clean verify
java -jar target/glitch-lab.jar
```

The build runs the regression suite and creates the application JAR with its dependencies in `target/lib/`. Keep the JAR beside that directory. In IntelliJ IDEA, open the root `pom.xml` as a Maven project, set the project SDK to 21, and run `org.glitchlab.app.Main`. The console identifies the project from the Maven or standard IntelliJ build location, even if the IDE uses a different working directory. With a custom build output location, set the working directory to the directory containing `pom.xml` and `input/`.

> **Save results you want to keep before starting another export.** The console automatically replaces `output/`, including when you save only a recipe. An interrupted export can leave partial results. Keep your originals in `input/`.

Press **Enter** at each prompt to apply scanlines to `a.png`. Open `output/comparison.png` to compare the result with the source. The full-size result is `output/frame-000000.png`. The folder also contains `original.png` and `recipe.json`.

To try the same effect on the puppy, copy `output/recipe.json` to `input/recipe.json`. Run the console again, choose **7**, accept the recipe, continue to the still preview, and enter `c.jpg` when prompted for the source. A recipe saves logical media names, parameters, timing and seeds. Keep the original media alongside a saved recipe to reproduce its pixels.

## Console

Enter filenames relative to `input/`, such as `a.png`, `f.mp4` or `frames/01.png`. Recipe JSON follows the same rule. Absolute paths, paths escaping `input/` and symbolic links in selected input paths are rejected. The console does not search other directories for missing media. Results and file diagnostics use project-relative names such as `input/a.png` and `output/`.

Use a directory of same-size frames for an image sequence, or type `:sequence` to choose frames in order and supply the source frame rate. If the console cannot find the project, check that `pom.xml` and `input/` are together. If a file is missing, put it in `input/` and enter its filename (omit the `input/` prefix).

| Mode | What to try |
| --- | --- |
| 1 · Single effect | Choose preferred or randomized settings, or enter parameters manually. |
| 2 · Stack | Add effects in execution order. The next effect receives the preceding result. |
| 3 · Variants | Generate several recipes and compare them on one source. |
| 4 · Animation | Use constant settings, manual start and end values, or generated comparisons. |
| 5 · Voronoi | Choose a source and a target. Try `d.png` and `e.png`. The morph rearranges source colors. |
| 6 · All effects | Compare weak, preferred and strong settings for each of the 15 ordinary effects. |
| 7 · Load | Open recipe JSON from `input/` and choose media for its identifiers. |
| 8 · Advanced | Edit timing, pauses, regions, parameters and stack order. Inspect, undo, redo or save. |
| 9 · Explore | Vary one effect across a grid while keeping renderer time fixed. |
| 0 · Exit | Close the console. |

Press Enter to accept a default. In a manual parameter row, leave a field blank to keep its value or enter `:fields` for individual prompts. Technical limits are enforced. Artistic ranges are suggestions. Regions use normalized left, top, right and bottom edges. Enter `:full` for the whole image or `:random` for a seeded region. Automatic selection omits Wave Distortion and Voronoi. Both are available explicitly.

### Video and output

Install **FFmpeg and FFprobe** for native video input or output. Put both on `PATH` or supply executable paths with `-Dglitchlab.ffmpeg=...` and `-Dglitchlab.ffprobe=...` before `-jar`. Still images, image sequences and GIF previews use Java. The native input decoder stores temporary PNGs, so plan for free space on the temporary and output drives.

The output menu offers a still preview (1), animation (2), recipe only (3), cancel (4), lossless MKV (5) and MP4 (6). Animation exports include numbered PNGs and recipe JSON. You can add a GIF preview. PNG samples include the exact endpoint and preserve the rendered pixel data. GIF timing and colors are approximate.

- **MKV** uses FFV1 with alpha and PCM audio. **MP4** uses H.264 with even dimensions and no alpha, plus AAC audio. Your FFmpeg build must include the corresponding encoders.
- Native export uses a constant frame rate. It resamples the first audio track of the main source to 48 kHz, inserts silence during source pauses and fills the final presentation tail with silence. Other tracks, subtitles and metadata are omitted.
- Use a lower export frame rate or a shorter clip for faster experiments. For a large comparison grid, start with `a.png` or `c.jpg`. See the [resource limits](DEVELOPER_GUIDE.md#resource-limits) before increasing a JVM limit.

## Java API

Run `mvn clean install` at the project root to install `org.glitchlab:glitch-lab:0.43.1` in your local Maven repository. Add this dependency to a Java 21 project.

```xml
<dependency>
  <groupId>org.glitchlab</groupId>
  <artifactId>glitch-lab</artifactId>
  <version>0.43.1</version>
</dependency>
```

The following method accepts a `BufferedImage` and returns a new image. The explicit seed keeps repeated calls reproducible.

```java
import java.awt.image.BufferedImage;
import java.util.Map;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.effects.RGBSplitEffect;

public final class Split {
    public static BufferedImage render(BufferedImage input) {
        var settings = new RGBSplitEffect.Parameters(0.02, 0);
        var curve = EffectParameterPolicies.RGB_SPLIT.createConstantTrajectory(settings);
        var entry = new EffectStackEntry<>(4172L, 0, curve, EffectRegion.FULL_IMAGE);
        var recipe = new Recipe("source", new EffectStack().addConfiguredEffect(entry));
        var sources = Map.of("source", FrameSource.fromStillImage(input));
        return RecipeRenderer.prepareRecipe(recipe, sources).renderFirstFrame();
    }
}
```

For moving input, supply a `FrameSource` and call `renderFrameAtTime(seconds)` on the prepared recipe. Use `RecipeJsonCodec.encodeRecipe` and `decodeRecipe` to exchange recipes. The core API operates on images and frames in memory and requires no filesystem paths. For file-based processing, `Main.exportStillFrame` and `Main.exportAnimation` accept relative and absolute Java `Path` values for both media and destination. Relative API paths are resolved from the calling JVM's working directory (for example, `Path.of("input", "a.png")`), independent of the console's project root. API calls return the actual output directory. Pass `false` for replacement to preserve an existing destination. See the [developer guide](DEVELOPER_GUIDE.md) for API contracts, timing, algorithms, tests and extension points.

## Examples

Both editions contain the same library, tests, build file, documentation and six inputs. The **complete edition** adds `examples/consumer/` and `examples/media/`. These instructions apply when that folder is present.

From the project root, build the library and compile the independent consumer project.

```sh
mvn clean install
mvn -f examples/consumer/pom.xml compile
```

Run any of the following commands from the root. For Windows, replace both `:` separators inside the quoted classpath with `;`. In an IDE, import the consumer POM, use the Glitch Lab root as the working directory and pass the arguments after the class name as program arguments.

```sh
java -cp "examples/consumer/target/classes:target/glitch-lab.jar:target/lib/*" Consumer
java -cp "examples/consumer/target/classes:target/glitch-lab.jar:target/lib/*" FrameProcessingConsumer
java -cp "examples/consumer/target/classes:target/glitch-lab.jar:target/lib/*" Example examples/media/mallard.png examples/media/street.mp4 examples/media/portrait.png example-output 9.6 6
```

`Consumer` demonstrates direct composition, morphing and generation. `FrameProcessingConsumer` supplies moving frames in memory. `Example` takes the still, clip, target, destination, playback seconds and optional FPS (default 24). It produces a glitched duck in `example-output/mallard/` and a street interruption with a reversible portrait morph in `example-output/street/video.mkv`. If a destination exists, a fresh child directory holds the new result. The 6 FPS preview keeps the export smaller. Allow several GB of free working space, especially at 24 FPS.

## Media credits

The sample files are dedicated to the public domain under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/). The links open the source records. The two appearances of each example asset have identical contents. Only filenames and storage formats differ from the downloaded media. Credits identify the creators and do not imply endorsement.

| Input | Example filename | Subject | Creator | Source |
| --- | --- | --- | --- | --- |
| [a.png](https://pixabay.com/photos/girl-woman-smile-smiling-teeth-2227995/) | — | Smiling brunette | Claudio_Scott | Pixabay |
| [b.png](https://commons.wikimedia.org/wiki/File:Black_bearded_man_smiling,_2442565.jpg) | — | Smiling man | Leroy Skalstad | Wikimedia Commons, via Pixabay |
| [c.jpg](https://pixabay.com/photos/pitbull-dog-puppy-canine-portrait-109885/) | — | Pit bull puppy, close-up | ArtTower | Pixabay |
| [d.png](https://commons.wikimedia.org/wiki/File:Duck_Portrait.jpg) | `mallard.png` | Female mallard | Bobbydraco | Wikimedia Commons |
| [e.png](https://commons.wikimedia.org/wiki/File:Pexels-george-desipris-818261.jpg) | `portrait.png` | Bearded man in monochrome | George Desipris | Wikimedia Commons, via Pexels |
| [f.mp4](https://pixabay.com/videos/snow-snowfall-ankara-turkey-winter-18454/) | `street.mp4` | Snowy traffic in Ankara | wastedgeneration | Pixabay |

[Section 4 of the Pixabay terms](https://pixabay.com/service/terms/) assigns CC0 to works published before January 9, 2019. The three direct Pixabay sources were published in 2017, 2013 and 2018 respectively. The Commons records specify CC0 for each photograph. The two portrait inputs `a.png` and `c.jpg` retain the supplied 1,365 × 2,048 dimensions. The street clip has a silent stereo track.

## Mathematical attributions

This section is the mathematical provenance register for the source comments. It distinguishes algorithm references, published constants and Glitch Lab's choices. The [developer guide](DEVELOPER_GUIDE.md) explains the formulas and the Java methods that implement them.

### Color and image processing

| Use in Glitch Lab | Credit and scope |
| --- | --- |
| Packed pixels, coordinate wrapping and hue sorting | Java SE 21 [ColorModel](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/image/ColorModel.html#getRGBdefault%28%29), [Math](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Math.html), [Color.RGBtoHSB](https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/Color.html#RGBtoHSB%28int,int,int,float%5B%5D%29), [Float](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Float.html) and the [Java Language Specification](https://docs.oracle.com/javase/specs/jls/se21/html/) define the representations and operations. |
| Luma, chroma, smear, quantization, compression and sorting | [ITU-R BT.601](https://www.itu.int/rec/R-REC-BT.601) and [Khronos Data Format `15.1.2](https://registry.khronos.org/DataFormat/specs/1.4/dataformat.1.4.inline.html) give the encoded RGB weights. `ColorMath` keeps the integer numerator `299R + 587G + 114B`, solves the luma equation for green and bounds the common chroma multiplier. |
| Opacity and spatial sampling | Linear and bilinear interpolation weight each color by distance and opacity. Glitch Lab handles zero total opacity and edge taps according to each effect. The guide derives the weights, coordinate mapping and prefix sums. |
| Color matching | [IEC sRGB transfer as published by W3C](https://www.w3.org/TR/css-color-4/#color-conversion-code) and [Björn Ottosson’s Oklab](https://bottosson.github.io/posts/oklab/) supply linearization, the two forward matrices updated January 2021 and the cube roots. Ottosson offers the reference conversion under public-domain or MIT terms. Glitch Lab adds opacity and position features. |
| Compression artifacts | Nasir Ahmed, T. Natarajan and K. R. Rao, [Discrete Cosine Transform](https://doi.org/10.1109/T-C.1974.223784) (1974). The separable orthonormal DCT-II uses the luminance weights from [ITU-T T.81, Annex K, Table K.1](https://www.w3.org/Graphics/JPEG/itu-t81), also reproduced in [RFC 2435, Appendix A](https://www.rfc-editor.org/rfc/rfc2435.html#appendix-A). Severity scaling, edge replication and block-size handling are part of the effect. |
| Ordered dithering | Bryce E. Bayer, [An Optimum Method for Two-Level Rendition of Continuous-Tone Pictures](https://ndlsearch.ndl.go.jp/en/books/R100000136-I1570009749134624128) (1973). The 4 × 4 rank orientation follows the pattern documented by [Robert Munafo](https://mrob.com/pub/muency/ordereddithering.html). Glitch Lab centers each threshold in its rank interval. |
| Scanlines, tear, dropout, jitter, noise, block corruption, RGB split, VHS roll and waves | The renderers combine pixel-center sampling, interval overlap, modular coordinates, piecewise linear profiles, sinusoidal or raised-cosine envelopes, and seeded variation. The artistic parameter ranges, timing, fallbacks and combinations are implementation choices. See the [effect walkthroughs](DEVELOPER_GUIDE.md#ordinary-effects). |

### Sampling and animation

- **Mixing and seeded variation.** David Stafford’s [Mix13](https://zimbry.blogspot.com/2011/09/better-bit-mixing-improving-on.html) uses shifts 30, 27 and 31 with multipliers `0xbf58476d1ce4e5b9` and `0x94d049bb133111eb`. Sebastiano Vigna’s [SplitMix64](https://prng.di.unimi.it/splitmix64.c) publishes the same transform with a public-domain dedication. Glitch Lab combines separate addresses for seed, feature, property and time. The high 53 bits scaled by `2^-53` give a binary64 fraction, as in [OpenJDK SplittableRandom](https://github.com/openjdk/jdk11u-dev/blob/master/src/java.base/share/classes/java/util/SplittableRandom.java).
- **Feature offset.** `0x9e3779b97f4a7c15` equals `floor(2^64 × (√5 − 1) / 2)` and also appears in SplitMix64. The corresponding 32-bit value is `0x9e3779b9`.
- **Property offset.** [SquidLib CrossHash](https://github.com/yellowstonegames/SquidLib/blob/7457c5b5292a68a90267a23de95cd7c6165eb919/squidlib-util/src/main/java/squidpony/squidmath/CrossHash.java), by Eben Howard, Tommy Ettinger and contributors, documents Neely’s number. Reading `HARGNALLINSCLOPIOPEEPIO` in base 29, keeping the low 64 bits and rotating right 42 bits gives `0x632be59bd9b4e019`.
- **Time offset.** `0xd1b54a32d192ed03` equals `floor(2^64/g)` where `g > 1` solves `g^4 = g + 1`. See [Martin Roberts on generalized golden ratios](https://extremelearning.com.au/unreasonable-effectiveness-of-quasirandom-sequences/) and [SquidLib DiverRNG](https://github.com/yellowstonegames/SquidLib/blob/7457c5b5292a68a90267a23de95cd7c6165eb919/squidlib-util/src/main/java/squidpony/squidmath/DiverRNG.java). Both SquidLib references point to Apache-2.0 source. The numerical matches establish precedent for the offsets.
- **Sampling.** The generator uses [Java Random](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/Random.html) and [RandomGenerator](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/random/RandomGenerator.html). The triangular quantile follows inverse-transform sampling, as documented by Steven P. Millard in [EnvStats](https://search.r-project.org/CRAN/refmans/EnvStats/html/Triangular.html). The partial shuffle for damaged lines and the morph tie ordering use [Fisher–Yates](https://xlinux.nist.gov/dads/HTML/fisherYatesShuffle.html), by Ronald Fisher and Frank Yates, with Richard Durstenfeld’s in-place formulation.
- **Time.** Cubic Hermite interpolation with zero endpoint slopes gives `3u² − 2u³`. The renderer integrates hold, linear and smooth frequency curves analytically. Seed offsets, selection probabilities and artistic defaults do not imply statistically independent streams.

### Voronoi morph

[Spu7Nix’s obamify](https://github.com/Spu7Nix/obamify) inspired pixel rearrangement, proximity-aware matching and [site motion](https://github.com/Spu7Nix/obamify/blob/main/src/app/morph_sim.rs), including the 0.95-cell separation cutoff. Glitch Lab uses a rectangular grid, an opacity-aware matching objective, bounded pair swaps and an exact CPU nearest-site search. The upstream MIT notice appears below.

- **Geometry and assignment.** Georgy Voronoy’s nearest-site partition and Jon Louis Bentley’s [k-d tree](https://doi.org/10.1145/361002.361007) underpin rasterization and matching. The implementation uses Euclidean bounds, live counts, and bucket rings measured in [Chebyshev distance](https://docs.scipy.org/doc/scipy/reference/generated/scipy.spatial.distance.chebyshev.html). The eight-direction contrast samples at radii 1 and 3, scarcity histogram, weighted priorities and improving swaps are Glitch Lab heuristics. Weighted ordering uses the exponential quantile `−log(1−u)/rate`. The refinement seed offset `0x5d3d01ab04c73111` has no documented derivation.
- **Motion.** Craig Reynolds’ [Boids](https://www.red3d.com/cwr/boids/) describes related separation and alignment behavior. The offset simulation uses [semi-implicit Euler integration](https://mujoco.readthedocs.io/en/2.2.1/computation.html) and the isolated unit-mass spring relation `c = 2√k`. Coincident sites use indexed directions with the 32-bit golden-ratio value and `0x85ebca6b`, a multiplier also found in Austin Appleby’s [MurmurHash3](https://github.com/aappleby/smhasher/blob/master/src/MurmurHash3.cpp). Force scales, velocity limits and the final fade belong to this simulation.

### Software and media tools

[FasterXML Jackson](https://github.com/FasterXML/jackson) handles recipe JSON. Maven resolves Databind and Core 2.21.9 and Annotations 2.21 under [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0). Keep the original dependency JARs and their notices together if you distribute a build. Glitch Lab uses separately installed [FFmpeg](https://ffmpeg.org/ffmpeg.html) and FFprobe. Its source-time and audio schedule uses the documented [trim, resample, silence and concatenation filters](https://ffmpeg.org/ffmpeg-filters.html).

## License

Glitch Lab source and documentation use the MIT License. The [sample media](#media-credits) and external software have their own terms. The second copyright line preserves the obamify notice for the morph implementation.

```text
MIT License

Copyright (c) 2026 Glitch Lab contributors
Copyright (c) 2025 Spu7Nix

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
