# Glitch Lab developer guide

Start with [build and usage](README.md#first-render). For a first integration, compile the [still-image method](README.md#java-api) against the local Maven artifact. For attribution and the origin of fixed constants, see the [mathematical references](README.md#mathematical-attributions).

| Task | Where to look |
| --- | --- |
| Render a frame or integrate a decoder | [Architecture](#architecture) and [rendering from Java](#rendering-from-java) |
| Change pixel math or sampling | [Shared numerical and image resources](#shared-numerical-and-image-resources) |
| Find an effect, its settings or algorithm | [Ordinary effects](#ordinary-effects) |
| Generate settings, keyframes or activation curves | [Generation and timing](#generation-and-timing) |
| Configure matching, motion and rendering | [Voronoi morph](#voronoi-morph) |
| Bind sources and work with files | [Recipe and application](#recipe-and-application), [JSON schema](#json-schema) and [native media](#native-media-and-presentation-clock) |
| Set memory and export budgets | [Resource limits](#resource-limits) |
| Add functionality or test a change | [Extending an effect](#extending-an-effect) and [verification](#verification) |

## Architecture

Each package below is under [`org.glitchlab`](src/main/java/org/glitchlab). The Java sources expose public names and signatures. Source comments use class names as pointers into the relevant sections of this guide.

| Package | Responsibility |
| --- | --- |
| [`api`](src/main/java/org/glitchlab/api) | Frame effects, steps, renderer context, normalized regions and ordered execution |
| [`api.generation`](src/main/java/org/glitchlab/api/generation) | Catalog, typed policies, generation, keyframes, activation and integrated frequency |
| [`api.stack`](src/main/java/org/glitchlab/api/stack) | Immutable occurrences and resolved steps |
| [`api.recipe`](src/main/java/org/glitchlab/api/recipe) | Source scheduling, strict JSON, preparation and rendering |
| [`effects`](src/main/java/org/glitchlab/effects) and [`thresholds`](src/main/java/org/glitchlab/thresholds) | Renderers, validated parameter records and artistic guidance |
| [`api.morph`](src/main/java/org/glitchlab/api/morph) | Public Voronoi settings, playback and plans |
| [`internal`](src/main/java/org/glitchlab/internal) and [`internal.morph`](src/main/java/org/glitchlab/internal/morph) | Implementation details for pixels, interpolation, randomness, assignment, motion and rasterization |
| [`app`](src/main/java/org/glitchlab/app) | Console, explicit-path exports, source binding, temporary media and encoding |

### Rendering from Java

Choose the smallest interface that owns the work you need.

1. For one effect, call `apply(input, parameters, context)`. Use `EffectPipeline.apply` for several explicit steps.
2. For many frames, create a `Recipe` with an immutable `EffectStack`. Bind a `FrameSource` for each logical identifier, prepare once, then sample output times as needed. `addConstantEffect` and `addAnimatedEffect` create a new renderer seed. Retain the resulting recipe to replay it or call `addConfiguredEffect` with an explicit seed.
3. For a local file export, use `Main.exportStillFrame` or `Main.exportAnimation`. Supply a path for each source ID and an FPS map only for sequence directories. The final boolean grants permission to replace the destination. When it is false and the directory exists, the application selects a new child. Each method returns the directory it actually used.

Here is a complete in-memory animation. A still image acts as the source for three seconds. The maximum channel shift reaches 4% halfway through and returns to zero. A fixed renderer seed separates changes in the curve from changes in the visual noise.

```java
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.PreparedRecipe;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.effects.RGBSplitEffect.Parameters;

public final class Pulse {
    public static PreparedRecipe prepare(BufferedImage image) {
        var policy = EffectParameterPolicies.RGB_SPLIT;
        var curve = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0.0, new Parameters(0, 0), InterpolationMode.SMOOTH),
                new Keyframe<>(1.5, new Parameters(0.04, 0), InterpolationMode.SMOOTH),
                new Keyframe<>(3.0, new Parameters(0, 0), InterpolationMode.HOLD)));
        var entry = new EffectStackEntry<>(4172L, 0, curve, EffectRegion.FULL_IMAGE);
        var stack = new EffectStack().addConfiguredEffect(entry);
        var recipe = new Recipe("main", stack, 3.0, List.of());
        return RecipeRenderer.prepareRecipe(recipe,
                Map.of("main", FrameSource.fromStillImage(image)));
    }
}
```

Assign `var prepared = Pulse.prepare(image)` once, then `prepared.renderFrameAtTime(1.5)`, `prepared.renderFirstFrame()` or `prepared.renderFrameAtTime(3.0)` in any order. For a moving source, supply stable dimensions, a finite duration and deterministic `frameAt(mediaTimeSeconds)` including the exact endpoint. A still source has duration zero. The caller owns the decoder and closes it after the final read. The provider rules below apply to concurrent requests.

### Execution flow

The core accepts images, typed parameters, immutable recipes and in-memory `FrameSource` providers. The application binds paths, manages temporary resources and invokes the core. The console adds prompts, presets, path checks and automatic output replacement.

```
CLI / programmatic caller       immutable Recipe
     |                                |
     +-- MediaSources -> FrameSource bindings
                                      |
                            RecipeRenderer.prepareRecipe
                                      |
                           PreparedRecipe + bound effects
                                      |
                              renderFrameAtTime(t)
                                      |
                         EffectPipeline -> owned ARGB image
                                      |
                             RecipeExporter -> PNGs
                                      |
                            optional GIF / MKV / MP4
```

A `Recipe` contains the main logical source identifier, an ordered `EffectStack`, duration and source pauses. It does not store paths, random-generation commands, or prepared geometry. `EffectStackEntry` combines seed, renderer offset, typed `ParameterTrajectory`, region, start and activation. `EffectDefinition` owns effect construction and preparation requirements. `EffectParameterPolicies` holds the authoritative ordered typed policies. `EffectCatalog` derives its enumeration. A constant parameter record is represented as a one-keyframe trajectory. Even with constant settings, an effect can still use elapsed time or a moving source.

### Shared resources and effect contracts — EffectPipeline, EffectStep, FrameEffect

`FrameEffect<P>.apply` consumes a read-only image, typed parameters and `EffectContext`. It must return a new same-sized `TYPE_INT_ARGB` image. `EffectPipeline.apply` snapshots the step list, copies the input when empty, then passes each result to the next step. `EffectStep.applyWithOriginalImage` validates shape/type/storage and applies the region after rendering the full image. This protects proportional settings and sampling geometry from region size. `validateEffectOutput` detects the same image or DataBuffer as the incoming or original image, but cannot detect arbitrary separately wrapped aliases. Custom renderers must honor the ownership contract. A region is not a cropped input.

### Shared resources and effect contracts — EffectRegion

Coordinates are normalized edges, left/top inclusive, right/bottom exclusive. Pixel column i is selected when its center `(i+0.5)/width` is inside. `calculateFirstPixelIndexAtOrBeyondEdge` computes `ceil(edge*width-0.5)` and clamps to the raster. For a width-five image, centers are .1,.3,.5,.7,.9. Region [.3,.7) includes columns 1 and 2. `retainSelectedChanges` copies the prior frame, writes the selected rectangle using the full-image row stride, and leaves other pixels untouched. Empty rectangles return a copy. Full regions skip the merge.

## Shared numerical and image resources

### Shared resources and effect contracts — ARGB

Java packed ARGB has four unsigned bytes inside a signed int. `0x80FF4000` means alpha 128, red 255, green 64, blue 0. `getAlpha` unsigned-shifts 24 places. `getChannelValue` shifts and masks with 255. `packPixel` and `packRGB` OR disjoint slots. Supply bounded channels, not arbitrary integers. `replaceRGB` keeps original alpha and requires alpha-free replacement bits. `replaceRedAndBlue` keeps alpha and green. No color space or opacity conversion occurs. Hidden RGB beneath zero alpha is still data. `CHANNEL_MASK` denotes bits and `MAX_CHANNEL_VALUE` denotes an arithmetic bound, though both equal 255. See Java `ColorModel.getRGBdefault()`.

### Shared resources and effect contracts — ImageSupport

`createARGBCopy` allocates a canonical contiguous int-backed raster and reads decoded colors into it with `getRGB`. This handles subimages, unusual strides, indexed and premultiplied images. `getWritableARGBPixels` exposes the actual int array. It is safe only on a freshly owned contiguous ARGB raster. It neither creates a copy nor proves ownership. Do not pass borrowed provider images or subimages to it. PreparedRecipe snapshots provider frames while holding the provider monitor, since custom providers may return the same mutable buffer. Determinism also requires stable provider content. A snapshot of a map is not a snapshot of every future frame.

### Shared resources and effect contracts — ColorMath

Encoded BT.601-style luma is `Y=(299R+587G+114B)/1000`. `calculateIntegerLumaSum` retains the exact integer numerator (max 255000). `calculateLuma` divides by 1000, `calculateNormalizedLuma` by 255000. For RGB (255,0,0), Y=76.245, not physical linear-light luminance. For a desired luma Y and color differences dR,dB, the unchanged luma constraint yields `dG=−(.299*dR+.114*dB)/.587`. `calculateGreenDifference` implements this. `reconstructPixelAtLuma` builds channels Y+m*d with a common multiplier m. For positive d, `(255−Y)/d` is the upper bound. For negative d, `−Y/d`. For zero use neutral bound 1. `calculateGamutMultiplier` takes the minimum of those bounds and 1. For example, Y=220 and dR=100 give m≤.35, so saturation is reduced instead of independently clipping red and distorting luma. `roundToChannelValue` rounds then clamps. Quantization introduces small luma error. The three-difference overload retains caller-computed differences, avoiding changed floating-point rounding. `blendRGBPreservingAlpha` interpolates encoded colors, ignoring replacement alpha and retaining destination alpha. Noise and dropout use that contract. Spatial sampling uses opacity-weighted interpolation.

### Shared resources and effect contracts — PixelCoordinates, PixelInterpolation

`packCoordinates` concatenates row and unsigned column bits into one unique long logical address. Raster indexing is `row*width+column`. `getPixelOrFallback` checks long bounds before narrowing. `getWrappedPixel` uses floor-mod (−1 wraps to width−1). `getPixelWithEdgePolicy` chooses those two semantics. `getRowPixelOrFallback` keeps the destination pixel when a shifted row sample is outside. `getPixelAtClampedCoordinates` fills partial blocks by repeating right/bottom edges and assumes nonnegative coordinates. `clampSourceCoordinate` clamps long before narrowing.

For a fractional point `(x,y)=(2.25,3.5)`, bilinear distance shares are .375,.125,.375,.125. `interpolateChannel` fetches four neighbors using the fallback policy, multiplies each share w by opacity a and divides weighted color by total opacity using `C=sum(w*a*C)/sum(w*a)`. Invisible RGB cannot tint visible colors. At zero total weight, use original channel. `blendTwoPixels` and `blendFourPixels` also calculate output alpha and return straight RGB. Identical packed pixels are retained exactly, whereas a genuinely mixed zero-rounded-alpha result is transparent black. For example, a half-weight opaque red and a half-weight fully transparent blue give output alpha 128 (rounded) and red RGB (255,0,0), not purple. Two half-weight opaque red and blue pixels give RGB (128,0,128). These are not linear-light color interpolation. Chroma block statistics and trajectory coordinate interpolation intentionally have different contracts.

### Shared resources and effect contracts — ProceduralRandom, EffectContext

Separate parameter-generation randomness (a sequential seeded `Random`) from render-time feature randomness (addressed by seed, feature, property, time step). `randomAtTimeStep` mixes each long with role-specific offsets, XORs the mixed terms, mixes again, and maps the top 53 bits to a binary64 fraction by multiplying by 2^-53. Java overflow is deliberate modulo 2^64. `mixBits` uses Stafford Mix13. The offsets separate the roles of feature, property and time. Each term is independently mixed before XOR, making the address computation independent of evaluation order. XOR is commutative, and offsets do not prove collision freedom or statistical independence of streams. See the [mathematical attributions](README.md#sampling-and-animation) for the derivation of each offset. `stableRandom` fixes step zero. `smoothRandomAtControlPosition` splits position into integer i and fraction u, draws addresses i and i+1 and interpolates with `u²(3−2u)`. At u=0 the exact first address is returned. Slopes vanish at the join. Signed wrappers use `2u−1`. Nonnegative random control position must remain below 2^52 because binary64 spacing becomes one there. The context holds seed and renderer-local elapsed seconds, optionally integrated cycles. No frame counter or persistent generator is required. Seeking frames out of order produces the same result.

### Shared resources and effect contracts — ParameterValidation

Normalized values must be finite and in [0,1]. NaN is not a valid parameter. Technical validation in immutable record constructors protects the renderer. `DoubleRange` and `IntRange` describe artistic inclusive min/preferred/max, with optional preferred values. Neither restricts manually valid settings. `BooleanPreference` describes the sampling policy for a boolean choice.

## Ordinary effects

Each ordinary renderer returns a new frame with the same dimensions as the source. This table lists the record fields in declaration order for `SamplingPolicy.EXACT_PREFERRED`. Fractions in the table denote real division. In Java, write `50 / 255.0` to avoid integer division. Select `:fields` in the console to see technical limits and current guidance for a particular mode. Each entry links to its validated parameter record. The corresponding `Thresholds` classes in [thresholds](src/main/java/org/glitchlab/thresholds) supply artistic bounds.

| Effect | Preferred settings |
| --- | --- |
| [ScanLines](src/main/java/org/glitchlab/effects/ScanLineEffect.java) | `nominalScanlineCount=120`, `thicknessFraction=0.45`, `darkness=50/255`, `randomizeDarkness=true`, `transitionLines=true` |
| [Noise](src/main/java/org/glitchlab/effects/NoiseEffect.java) | `blockRowCount=120`, `blockActivationProbability=0.3`, `maxBrightnessChange=25/255`, `allowColorBlocks=false`, `blendStrength=0.65` |
| [HorizontalTear](src/main/java/org/glitchlab/effects/HorizontalTearEffect.java) | `nominalBandCount=60`, `tearStartProbability=0.1`, `maxShiftFraction=0.03`, `maxTearHeightFraction=1/6`, `displacementProfile=DECREASING` |
| [RGBSplit](src/main/java/org/glitchlab/effects/RGBSplitEffect.java) | `shiftFraction=0.02`, `directionDegrees=0.0` |
| [DeadPixel](src/main/java/org/glitchlab/effects/DeadPixelEffect.java) | `pixelDamageProbability=0.006`, `damagedRows=2`, `damagedColumns=2`, `colorMode=MIXED` |
| [BlockCorruption](src/main/java/org/glitchlab/effects/BlockCorruptionEffect.java) | `blockSizeFraction=0.1`, `blockActivationProbability=0.3`, `maxShiftFraction=0.2`, `mode=MIXED` |
| [VHSRoll](src/main/java/org/glitchlab/effects/VHSRollEffect.java) | `bandHeightFraction=0.25`, `shiftFraction=0.12`, `rollCyclesPerSecond=0.5`, `edgeShape=TAPERED` |
| [Jitter](src/main/java/org/glitchlab/effects/JitterEffect.java) | `maxShiftFraction=0.03`, `frequencyHz=4.0`, `mode=HORIZONTAL` |
| [SignalDropout](src/main/java/org/glitchlab/effects/SignalDropoutEffect.java) | `bandHeightFraction=0.075`, `bandActivationProbability=0.35`, `strength=0.7`, `mode=MIXED` |
| [ChromaticSmear](src/main/java/org/glitchlab/effects/ChromaticSmearEffect.java) | `lengthFraction=0.08`, `strength=0.85`, `direction=RIGHT` |
| [PixelSort](src/main/java/org/glitchlab/effects/PixelSortEffect.java) | `axis=HORIZONTAL`, `metric=LUMA`, `order=ASCENDING`, `minimumLuma=0.15`, `maximumLuma=0.85`, `maxRunFraction=0.4`, `runActivationProbability=1.0`, `blockSizePixels=1` |
| [BitDepthReduction](src/main/java/org/glitchlab/effects/BitDepthReductionEffect.java) | `bitsPerComponent=3`, `mode=RGB`, `dither=false` |
| [ChromaSubsampling](src/main/java/org/glitchlab/effects/ChromaSubsamplingEffect.java) | `horizontalSpacingFraction=0.1`, `verticalSpacingFraction=0.1`, `strength=0.85`, `mode=SHARP` |
| [WaveDistortion](src/main/java/org/glitchlab/effects/WaveDistortionEffect.java) | `amplitudeFraction=0.05`, `spatialCycles=2.0`, `temporalFrequencyHz=0.5`, `axis=HORIZONTAL`, `edgeBehavior=RETAINED` |
| [CompressionArtifact](src/main/java/org/glitchlab/effects/CompressionArtifactEffect.java) | `blockSizeFraction=0.04`, `severity=0.4`, `mode=FULL_COLOR` |

### Ordinary effects — BitDepthReductionEffect

For b bits, quantize to 2^b shades from 0 to 255 inclusive. Step is 255/(2^b−1). `roundToAvailableShade` rounds to the nearest grid point. Bayer ordered dithering indexes a periodic threshold matrix by row and column to perturb the rounding decision reproducibly. `reduceImagePrecision` distinguishes RGB channel quantization from luma quantization. `reduceLumaPrecision` uses common gamut reconstruction with the source's channel differences. Alpha remains unchanged. At full bit depth no shade reduction is needed. Technical range and mode-dependent artistic ranges are separate.

### Ordinary effects — BlockCorruptionEffect

Partition the frame into nominal blocks, including partial edge blocks. `corruptBlockPairs` visits adjacent blocks. `selectPairMode` resolves compatible pair operations and fallbacks, including repeating data from a feasible common source interval. `calculateRandomShift` uses the logical block address and clips source coordinates to valid bounds. `copyBlock` operates row-wise. `rotatePixelColors` rearranges channels, not bit precision or opacity. Distinguish activation probability per candidate from literal affected pixel coverage. Deterministic pair ordering prevents later writes from changing original samples.

### Ordinary effects — ChromaSubsamplingEffect

`calculateBlockSize` converts normalized spacing on each active axis to pixel block extent. Zero spacing disables that axis. `BlockColorAverages` sums red/blue differences weighted by opacity, excluding invisible color. `BlockCenterSamples` locates the centers of actual blocks including short boundary blocks. `interpolateBlockValues` uses center-to-center interpolation for smooth reconstruction. Sharp mode uses the block value. `blendBlockColor` applies chroma strength and reconstructs at the original pixel's encoded luma with `ColorMath`. This models loss of color resolution, not downsampling the entire RGB image.

### Ordinary effects — ChromaticSmearEffect

`smearImageLines` traverses rows or columns in the chosen direction. Capture the original line differences and opacity before writing. `LineColorSums` and `WeightedTrailSums` maintain prefix sums of values and index-weighted values. An interval sum is a difference of prefixes, allowing a linear-distance-weighted average without visiting the entire trail for every pixel. For example, values [2,5,9] yield prefix [0,2,7,16]. Range [1,3) sums to 14. `calculateRepeatedEdgeWeight` includes clamped repeated-edge contributions. Fractional radius blends neighboring integer trail results. `blendTrailWithOriginalColor` preserves destination luma and alpha via common gamut scaling. The prefix method makes work approximately linear in pixels, rather than pixels×trail length. Floating arithmetic may differ from naïve summation.

**Derivation of the prefix-moment calculation.** Let `v[i]` be opacity or opacity times a color difference, c the center, r the integer radius, and f=0.85/r. The earlier-side weighted sum is `S - f*(c*S-M)`, where `S=sum(v[i])` and `M=sum(i*v[i])` over the earlier interval. The later side is `S-f*(M-c*S)` and excludes c, already counted. Both S and M require two prefix reads. When a trail extends beyond an edge at distance e, the r−e missing samples all use the edge value. Their aggregate weight is `(r-e)*(1-f*(e+1+r)/2)`, because the distances form an arithmetic sequence. Divide the color-difference weighted sum by the corresponding opacity sum, not the number of positions. For a fractional radius r+q, independently compute the r and r+1 averages and blend by q. Radius zero uses the original sample. The line snapshot is necessary because writing the output in traversal order would otherwise feed prior changed pixels back into the trail. Very long lines may expose cancellation in the prefix differences. No universal error bound is claimed.

### Ordinary effects — CompressionArtifactEffect

A separable DCT decomposes a block into spatial frequencies. In one dimension, coefficients are weighted sums of `cos(pi*(x+.5)*k/N)`, with DC and AC normalization. Transform rows then columns. Quantize each coefficient by dividing by a severity-scaled step, rounding and multiplying back. JPEG T.81's luminance table supplies established relative frequency steps. This is an artistic simulation, not a JPEG encoder. `BlockTransform` caches cosine patterns and coefficient steps per invocation. `calculateHorizontalCoefficients`, `calculateRoundedVerticalCoefficients`, and restoration functions use separability. Skip zero frequency columns to avoid redundant dot products. Partial blocks use repeated edge samples and write only valid output pixels. Full color can clip channels independently. Luma-only reconstruction uses shared gamut scaling to preserve luma. Alpha is not compressed. See [color and image processing credits](README.md#color-and-image-processing).

### Ordinary effects — DeadPixelEffect

Select distinct damaged rows/columns without replacement with a partial Fisher–Yates shuffle. Swap a random remaining index into the current selection slot. Counts are absolute and capped by available rows/columns. Row/column damage precedence and independent individual pixel selection are deterministic. Stable addresses avoid changing all later choices if an unrelated pixel is skipped. Replacement modes choose damaged line or individual colors. Transparency handling follows the renderer contract.

### Ordinary effects — HorizontalTearEffect

Convert maximum height and displacement fractions into image-dependent bounds. `assignTearToBands` maps each selected tear onto row bands. A constant, increasing or decreasing profile distributes displacement over the original tear's length even if clipped at the image edge. `calculateBandShifts` resolves overlaps before `applyBandShifts`. `shiftPixelRow` samples the original row and retains destination edge pixels when source indices escape. This keeps geometry separate from pixel copying and avoids cascading a shifted result.

### Ordinary effects — JitterEffect

`calculateRandomShiftFraction` uses signed smooth procedural control positions (integrated intervals for variable rate). Multiply by image dimensions for pixel displacement. `shiftImage` inverse-samples each output position, with shared retained/wrapped edge policy. Fractional x/y shifts use four precomputed distance weights plus opacity-aware interpolation. A zero frequency holds the random control position rather than forcing zero displacement.

### Ordinary effects — NoiseEffect

`calculateBlockBoundaryInPixels` maps nominal grid coordinates to actual image boundaries. For selected blocks, `calculateOpacityWeightedColor` divides channel×alpha totals by opacity total (not pixel count), so transparent hidden RGB does not contribute. `randomBrightnessChange` supplies signed brightness perturbation. Optional palette branch supplies solid color. `blendBlock` interpolates replacement RGB while keeping each original alpha. Stable feature addressing allows blocks to evolve without frame history. Coverage is block activation probability.

### Ordinary effects — PixelSortEffect

Block side B divides the raster into complete B×B cells. Incomplete right/bottom strips remain unchanged. B=1 uses the same algorithm. Representative RGB is the rounded arithmetic average of encoded channels, computed with long sums as `(sum+floor(B²/2))/B²`. Any zero-alpha member makes the block ineligible. Partial alpha is transported exactly. Luma determines eligibility independently of sort metric (luma or hue). Runs stop at ineligible blocks or configured run length. A packed sortable key includes metric and original index, giving stable equal-value ordering. `sortBlockRun` copies original run pixels into contiguous scratch before moving full blocks row-by-row. This protects unread data. Disjoint runs preserve each block's internal positions. Complexity O(pixels + sum k log k). Storage bounded by active line and run size. Region masking can cut a block after rendering. Automated block side 1–2, preferred 1. Any positive manual side is valid, including one too large to fit (unchanged copy).

### Ordinary effects — RGBSplitEffect

Direction is degrees clockwise from right. Convert to radians, compute cosine/sine, scale by normalized displacement and image dimensions. Near-zero cardinal components are suppressed to avoid spurious fractional shifts from trig rounding. Inverse sample red and blue in opposite directions with opacity-weighted channel interpolation. Preserve original alpha and green. Shift modulation comes from the deterministic context, not the previous frame.

### Ordinary effects — ScanLineEffect

Nominal count sets spacing, independently of raster height. `calculateLineDarkness` derives stable variation. Covered rows and transition rows accumulate fractional darkness as line edges move between pixel centers. `addTransitionDarkness` handles fractional edge contributions. `darkenPixel` multiplies encoded RGB by retained brightness and rounds while preserving alpha. Darkness is not alpha. Keep normalized temporal darkness continuous. The preferred automated targets use their own artistic sampling policy. Manual regions need not satisfy the randomized scanline minimum.

### Ordinary effects — SignalDropoutEffect

`calculateLossBlend` uses a smooth seeded control sequence to lose and recover signal, independently by candidate band. `resolveBandMode` selects dark, washed-out or static replacement, or a seeded mixture. `applyBand` computes blend intensity. Gray replacement changes encoded RGB without modifying destination alpha. Static monochrome noise has its own stable per-pixel address. Coverage is a probability, not exact visible area.

### Ordinary effects — VHSRollEffect and WaveDistortionEffect

VHS roll uses signed cycles plus seed phase. Wrap into the circular image-height domain. Distance to band center selects affected rows. `calculateDisplacementEnvelope` applies sharp or raised-cosine taper, which tends smoothly to zero at edges. `displaceRow` wraps vertical samples and uses exact integer fast path or alpha-weighted two-pixel blend. Wave distortion computes sinusoidal spatial and temporal phase on both axes. Inverse-sampling offsets are simultaneous, not a pair of destructive passes. `calculateAxisDisplacements`, `sample`, and `resolveIndex` preserve distinct wrap/retain semantics. Signed frequencies can reverse. Phase positions are checked below 2^52. Wave remains manually accessible, excluded from random effect choice.

## Generation and timing

### Generation and temporal mathematics — EffectCatalog, EffectDefinition, EffectParameterPolicies, ParameterChoices, ParameterResolver, SamplingOptions

The typed definition owns renderer identity and parameter record type. The resolver selects the mode before bit depth, the scanline count before thickness, and active chroma axes before spacing. It resolves the two brightness bounds as one window. `ParameterChoices` creates immutable default/override maps keyed by trusted typed keys. `ParameterResolver` tracks consumed overrides, dispatches manual/preferred/random and rejects unused keys. A fixed structural parameter is not resampled at each automatic keyframe. Manual technical values may be outside the artistic targets. `EffectStackRecommendations` provides count and order suggestions while preserving the supplied order.

Use `EffectParameterPolicy.sampleParameters(seed, policy)` for a single draw and `createParameterTrajectory(seed, times)` for a sequence. The default `PREFERRED` policy draws numeric targets from a triangular distribution where a preferred value exists. The default probability for a weighted preferred category is 0.70. Equal-probability policies have their own rules. `UNIFORM` selects evenly across the supported choices. `EXACT_PREFERRED` resolves the settings shown above. Changing the draw order can change later values for the same seed.

`EffectStepFactory` evaluates a stack at the requested time. Scheduled steps use the local activation and parameter trajectories. A prepared operation also needs its bound renderer. Use `RecipeRenderer` when the stack includes a morph.

### Generation and temporal mathematics — ParameterSampler, RegionSampling

A uniform continuous draw uses `min+(max−min)*u`. Preferred triangular draw with mode m and split `(m−min)/(max−min)` uses `min+sqrt(u*(max−min)*(m−min))` below split, otherwise `max−sqrt((1−u)*(max−min)*(max−m))`. Fixed intervals return without consuming a draw. Integer uniform uses a long exclusive bound max+1. Preferred rounds triangular draws, so endpoint weights differ. Category preference uses configured 0.70 by default, otherwise distributes the remaining probability across alternatives. No mathematical justification for 0.70 is implied. Signed magnitudes draw sign separately. Circular angles draw around preferred direction then wrap. Nonempty axis masks are 1,2,3. For extreme finite endpoints, the midpoint and uniform selection use overflow-safe affine interpolation. Triangular selection falls back to power-of-two scaling when width or a branch product is nonfinite or subnormal. `RegionSampling` independently draws width/height then legal origins `(1−extent)*u`, applying scanline minimum height. This is not uniform area sampling. It stores resolved coordinates and seed-independent parameters, not a delayed random instruction.

**Why the triangular quantile has two square roots.** Put `t=(x−min)/(max−min)` and `q=(mode−min)/(max−min)`. The increasing triangular density on [0,q] integrates to `F(t)=t²/q`. The decreasing side has tail area `1−F(t)=(1−t)²/(1−q)`. Invert to obtain `t=sqrt(u*q)` if `u<q`, otherwise `t=1−sqrt((1−u)*(1−q))`. The degenerate cases q=0 and q=1 use only their nonempty branch. For min=0, mode=.25, max=1, u=.0625 gives t=.125. At u=.25, the result is exactly .25. `calculateTriangularQuantile` preserves the ordinary arithmetic for catalog settings. Its extreme-range branch scales all three endpoints by the same power of two, computes q without forming an overflowing width, and reconstructs x through shared overflow-safe interpolation. Scaling cancels in the ratio and changes neither the ideal density nor the intended mode. This avoids overflow and product underflow in the supported finite cases, not a promise of perfectly rounded continuous samples in every representable floating-point interval. `sampleDouble` and the integer counterpart deliberately consume no random draw for fixed/exact selections. Changing that detail changes later seeded draws.

### Temporal curve utilities — Interpolation mathematics, Integrated frequency

A key stores time, typed value and outgoing transition mode. `KeyframeMath.findKeyframeIndexAtOrBefore` binary-searches the greatest key ≤t, returning exact keys and endpoint extension. `calculateIntervalTimeFraction` normalizes elapsed interval. `evaluateValueAt` delegates interpolation after handling HOLD. LINEAR uses u. SMOOTH uses `s=u²(3−2u)`. HOLD uses 0 until the next key. `InterpolationMath.interpolateLinearlyWithinEndpoints` clamps rounding, `interpolateLinearlyWithoutOverflow` switches to weighted endpoints when subtraction overflows, and `interpolateAngleDegrees` takes the shortest arc with original signed half-turn tie. Counts round. Structural fields switch at their explicit transition. Do not conflate interpolation of scalar parameters, pixel colors and circular angles.

`ParameterTrajectory.calculateAccumulatedCyclesAtTime` integrates variable frequency from event-local time, independent of rendering order. For an interval of length D with elapsed d, u=d/D, mean interpolation progress is 0 for HOLD, u/2 for LINEAR, and u²(1−u/2) for SMOOTH (integrate the cubic and divide by u). Contribution is `d*((1−w)*f0+w*f1)`. A smooth ramp from 1 to 3 Hz over 2 seconds accumulates 4 cycles, including 1.375 cycles in its first second. `KeyframeMath.integrateKeyframeValues` accumulates chronological contributions and constant extension, including initial offset integral. `addIntegralContribution` rejects nonfinite totals, but cancellation and precision limits remain. Constant frequency uses direct multiplication. Activated strength and renderer clock are separate. Zero activation omits a step without resetting its local time. A HOLD jump has no finite derivative. The maximum smoothstep slope is 1.5 times the average slope.

### Generation and temporal mathematics — ActivationCurve, ParameterTrajectory, VoronoiMorphSampling

Activation is an immutable normalized scalar curve sharing keyframe search. Fade-in and fade-out use smoothstep. Touching ramps share a peak key rather than duplicating a timestamp. Each occurrence has its own time origin, seed, parameter trajectory and activation curve. The policy determines native activation when valid. Exact endpoints and fallback behavior are not a universal image crossfade. `VoronoiMorphSampling` samples the proximity parameter while retaining other fixed preparation controls. Prepared geometry fields cannot vary within a trajectory. Source pauses stop only the main media clock, not effect clocks or independent target sampling.

## Voronoi morph

For two images, call `VoronoiMorph.prepareMorphPlan(source, target, VoronoiMorphParameters.defaults(), 4172L)`. Sample `plan.renderAtProgress(p)` for `0 ≤ p ≤ 1`. Decreasing progress plays the same plan backwards. Reuse the plan across frames and rebuild it when the reference content or geometry changes. The default grid budget is 12,000 cells with 32 swap attempts per cell, center cropping, hybrid priority, proximity 0.025, attraction 1, repulsion 1.5 and alignment 0.6.

| Target selection | Processing order |
| --- | --- |
| `RANDOM` | Use a seeded random order. |
| `CONTRAST` | Process strong local contrast first. Sample eight directions at distances 1 and 3. |
| `WEIGHTED_RANDOM` | Order exponential draws with rate `0.25 + 4 × contrast`. |
| `COLOR_SCARCITY` | Favor target colors with a high initial match error and high relative demand in a coarse color histogram. |
| `HYBRID` | Order exponential draws with rate `0.25 + 2 × contrast + 2 × scarcity`. |

The histogram uses 16 bins per Oklab axis and four for opacity. A pseudocount of one keeps the demand ratio defined. A priority changes which target gets first choice of the available source cells. For example, in an image with a small red sign and a large red wall, reserving scarce red cells for a contrasting edge can keep the sign legible.

### Voronoi morph — image preparation and allocation limits

`VoronoiMorph.prepareMorphPlan` uses `PreparedImagesForMorphing.calculateGridDimensions` to choose a source-aspect grid within cell budget, then fits source and target to it. CENTER_CROP preserves aspect and removes symmetric excess. STRETCH scales axes independently. PAD leaves transparent uncovered areas. Distinguish grid coordinates (cell units) from output pixel units. Source colors are captured exactly at the prepared grid resolution, not blended between moving cells. The original images are not retained. Default source-sized output can be rendered at alternative same-aspect dimensions without preparing again.

### Voronoi morph — color assignment and nearest-neighbor search

Convert encoded sRGB channels to linear RGB (piecewise transfer function), then apply published Oklab matrices and cube roots. The matching vector uses opacity-weighted L,a,b and opacity, plus two diagonal-normalized position components multiplied by sqrt(proximity). Squared Euclidean distance therefore adds the intended weighted squared position penalty. Fully transparent cells compare equivalently in color while retaining original hidden RGB. Matching strategies order target cells randomly, by local contrast, weighted random, scarcity or hybrid. Local contrast samples Chebyshev-neighborhood distances. Priority does not change the chosen metric. The balanced k-d tree partitions greatest-spread features, tracks live counts, and uses subtree bounds to prune candidates. It searches only unmatched source sites, resolves ties deterministically, and is exact for the chosen local distance, not globally optimal assignment. `ColorAssignment` then attempts seeded pair swaps only when beneficial under its cost rule. Example target-to-source permutation [2,0,1] means target 0 receives original source site 2. The inverse mapping [1,2,0] drives motion. Source cell colors are conserved, not target palette replicated. Search worst case can be linear per query. No universal near-linear performance guarantee.

**Matching metric and priority.** `calculateCellFeature` sets x = c/255 for each 8-bit channel. Its linear sRGB value is x/12.92 for x≤0.04045, otherwise `((x+.055)/1.055)^2.4`. Multiply by Ottosson's LMS matrix, take cube roots componentwise, then multiply by the Oklab matrix. The six features are `[αL, αa, αb, α, (x+.5)s, (y+.5)s]`, where `s=sqrt(proximity)/hypot(width,height)`. The squared positional contribution is consequently proximity times squared displacement divided by grid diagonal squared. This metric is used only during assignment. Local contrast averages Euclidean color/opacity distances to the eight compass neighbors at distances 1 and 3, skipping those outside the grid, then divides all scores by the maximum (unless all zero). Scarcity averages two scores after dividing each by its own maximum. The scores are nearest source color error in four dimensions and `log1p(demand/(1+supply))` for the target's coarse color/opacity bin. The pseudocount avoids a zero denominator. The logarithm limits the dominance of high ratios. The target priority can be a uniform draw, negative contrast, negative scarcity or an exponential waiting time `-log1p(-u)/rate`, with rate `.25+4*contrast` or `.25+2*contrast+2*scarcity`. A larger rate increases the chance of an early draw. Seeded Fisher–Yates shuffling before the stable sort makes exact-key ties reproducible without favoring row order.

The greedy matching tree splits by feature coordinate and searches the closer branch first. A candidate in the farther branch cannot be nearer when the squared distance to the split plane exceeds the best squared distance so far. Equality must remain eligible for tie-breaking. Deletion marks a source cell consumed and updates live counts, allowing empty subtrees to be skipped without rebuilding the tree. Each source cell is assigned exactly once. Different cells may have identical colors. For example, a query with coordinate 0.2 at a split 0.6 has minimum possible farther-side squared error 0.16 on that coordinate alone. If the best complete squared distance is 0.09, skip that branch. If it is 0.16, inspect it for deterministic ties. This is a valid bound because all other squared terms are nonnegative. The refinement stage proposes seeded pairs of target indices. Accept only a strict reduction of their combined cost `(1+3*contrast)*squaredColorError+squaredSpatialError`. A swap changes two assignments but preserves the permutation. The bounded search can stop at a local solution. The color conversion has external attribution. Feature weighting, binning, scores and priorities are Glitch Lab heuristics specific to this implementation.

### Voronoi morph — spatial buckets and motion

`MorphTrajectory.simulateMorphTrajectory` validates assignment, inverts target-to-source mapping and prepares fixed 30 Hz simulation, 120 intervals/121 samples for ordinary morph preparation. Positions/velocities respond to attraction toward reference path, local separation and velocity alignment, with configured dimensionless multipliers. `SpatialBucketGrid` groups nearby sites into spatial buckets to limit neighborhood queries. Exact nearest search must still consider other buckets when their distance lower bound can beat the current best, including ties. Deterministic tie order and seeded zero-distance direction avoid traversal-dependent output. At arbitrary progress `interpolatePositionsAtProgress` reads adjacent stored positions, not a fresh simulation, so reverse/seek/repeat work from one plan. Physics constants are artistic/project implementation choices unless a documented external precedent exists.

**Motion integration.** Let d be displacement from the reference path and v its displacement velocity, with a unit-mass model. Spring k=36×attraction, damping c=2√k. The restoring contribution is `-k*d-c*v`. That damping is critical for the continuous isolated spring, not a stability proof of the interacting discrete system. For a nearby pair with distance r<.95, a repulsive force has magnitude `90*repulsion*(1-r/.95)` in the separation direction. Alignment for r<1.5 uses `2*alignment*(1-r/1.5)*(neighborVelocity-ownVelocity)`. Add the force to one site and subtract it from the other. Handle coincident positions with a stable indexed angle rather than division by zero. Bucket queries visit a bounded neighborhood and evaluate each unordered pair once. At dt=1/30, semi-implicit Euler updates velocity with `v'=clamp(v+dt*F)` before computing the displacement `d'=clamp(d+dt*v')`. Limits 16 per-axis speed and 3 per-axis displacement bound this artistic simulation. The reference position follows smoothstep travel and a separate smoothstep envelope fades residual displacement near arrival. Coordinate clamps keep sites within the grid. Playback reads the stored samples without stepping the simulation. Changing output FPS cannot change the prepared motion.

**Exact search.** A bucket is an axis-aligned rectangle. For point p, clamp each coordinate of p to that rectangle and square the difference. Sum the two squared differences to get a lower bound on any site in the bucket. If a bucket's lower bound is greater than the best site distance, skipping it is safe. Otherwise it may still contain the nearest site or an equal-distance lower-index tie. Moving sites can leave local buckets empty, so a fixed 3×3 search can miss the nearest site. The raster search must continue until the unvisited region cannot beat the best candidate. The simulation's bounded neighbor query has a different contract because only pairs within specified radii exert forces.

### Voronoi morph — exact nearest-site rasterization and prepared plans

`VoronoiMorphPlan.renderAtProgress(progress,width,height)` checks output dimensions and aspect by long cross-products. Pixel centers map to grid coordinates `(column+.5)*gridWidth/outputWidth`, similarly y. `VoronoiRaster.renderToDimensions` assigns each pixel to its nearest moving site with lowest source-index tie. Use the captured source site's packed ARGB. At exact endpoints the renderer can exploit regular-cell geometry. At the target, the inverse assignment identifies the source color. Arbitrary resolution still uses the same nearest-site metric. Grid resolution affects cell density. Output resolution affects sampled raster detail, not physics. LIVE_MAPPING uses current source content where fixed geometry maps it. FIXED_IMAGE uses captured source colors. Prepared effects still follow the ordered stack and preserve its dimensions.

### Voronoi preparation, assignment and motion — MorphLimits, VoronoiMorph, VoronoiMorphParameters

Retained primitive payload per prepared morph cell = 2×121×4 bytes + 2×4 bytes = 976 bytes (trajectory x/y, assignment int and ARGB int). Default 12,000 cells therefore retain about 11.17 MiB, before object headers, fitting, k-d tree, forces, provider buffers and raster scratch. `RecipeRenderer` preflight sums per-occurrence estimates against the 256 MiB default aggregate per recipe (override `-Dglitchlab.maxRetainedPreparationBytes=<bytes>` or explicit budget method). Separate `glitchlab.maxMorphTrajectoryCoordinates` default 32 million floats (~122 MiB) and `glitchlab.maxMorphOutputPixels` default 32 million ints (~122 MiB) guard per-plan trajectory/output. The latter is capped below Java array capacity. Division before multiplication avoids overflow. Refinement work default 10 million proposals with explicit preparation overload. These are generous policy estimates, not total heap reservations. Choose lower limits for smaller heaps/concurrent jobs. Changes to properties during preparation are unsupported.

## Recipe and application

`Recipe.calculateSourceTimeAtOutputTime` sums playing intervals rather than subtracting large accumulated pause totals. For duration 1.2 and pause [.2,.4], output .3 samples source .2. Output .6 samples source .4. The first pass in `RecipeRenderer.inspectPreparation` validates binding metadata, reference times, duration and memory before frame reads. `validateRecipe` exposes that same cheap check to application. The second pass binds each effect in order. A prepared occurrence captures only its already-bound prefix at its capture output time and independently reads its target at target-media time. Later effects cannot influence the captured reference. `PreparedRecipe.renderFrameAtTime` uses bound effects and a stable copied provider frame. No separate morph rendering pipeline or global cache is necessary.

An activation curve validates normalized values and ordered times. Its slope describes how fast the strength changes. On a smoothstep interval of duration d, the derivative of the normalized curve is `6u(1−u)/d`, peaking at `1.5/d`. Multiply by the endpoint difference for the scalar rate. HOLD can jump at the boundary. This rate is a useful explanation, not a technical rejection rule. Likewise, the temporal frequency extractor returns cycles per second for phase integration, not an interchangeable measure of artistic intensity.

### JSON schema

`RecipeJsonCodec.encodeRecipe(recipe)` produces a JSON string. `RecipeJsonCodec.decodeRecipe(json)` reconstructs the resolved recipe. Schema 2 stores **logical** identifiers. Supply the corresponding files or providers when preparing the recipe. A minimal still with an empty stack reads as follows.

```json
{
  "schemaVersion": 2,
  "sourceId": "source",
  "durationSeconds": 0,
  "sourcePauses": [],
  "effects": []
}
```

Each pause has `startSeconds` and `endSeconds`. Keep the intervals ordered, nonoverlapping and within the output duration. Each effect stores its case-sensitive `effect` name, signed 64-bit `seed`, `rendererTimeOffsetSeconds`, `startTimeSeconds`, `region`, `activationKeyframes` and `parameterKeyframes`. A region holds `left`, `top`, `right` and `bottom`. A keyframe has `seconds`, `value` and `transitionModeToNext`. The value is a normalized activation or a complete typed parameter record. Keep the seed as an integer when round-tripping through other languages.

Only registered parameter types are read. Duplicate, missing, unknown or null fields, trailing tokens, enum ordinals, unsupported versions and scalar coercions are rejected. Constructor validation also applies to decoded values. Prepared geometry and filesystem paths stay outside the document.

### Configuration and execution

`Main` owns file selection and persistence. Builders get application-owned `RecipeFiles` load/save commands, without paths or project-directory knowledge. A guided recipe can enter advanced editing repeatedly. Successful immutable snapshots form undo/redo history. Main save writes `output/recipe.json` after encoding and safe replacement. No media binding required. `ConsoleInput` uses trusted declared record components, annotated units and typed constructors. It invokes component accessors and canonical constructors, not user-selected classes. Enum-dependent threshold hints show alternatives. Dependent numeric ranges use current sibling values. Invalid canonical construction rolls back the edit. The annotations are advisory metadata, not a second validator.

The console identifies its project from `Main`'s code location using the Maven `target/classes` or `target/glitch-lab.jar` layout or IntelliJ's `out/production/<module>` layout. For other layouts it validates the launch directory itself. It never searches parent or sibling directories for media or projects. The root must contain `pom.xml` and a real `input/` directory. `OutputWorkspace` validates input-relative names (including child sequence frames), rejecting absolute names, directory escape and symbolic links. Real paths are used internally for containment checks and output replacement. The console displays project-relative paths and suppresses unmapped machine paths in shared-loader diagnostics. `output/` must be a direct, unlinked project directory. Replacement validates existing directory aliases, overlap with selected inputs, current working directory and nested project markers before deletion. Comparison variants are all validated and their work aggregated. Sweeps reject prepared effects and check the planned sample count. A contact sheet bounds thumbnails plus final raster (`glitchlab.maxComparisonPixels`, default 32 million pixels, roughly 128 MB of int payload). JSON input bytes are bounded before decode and malformed UTF-8 is rejected. Native prerequisites and the audio graph are checked before deletion. The CLI replaces `output/` without confirmation after inexpensive checks. Replacement is nontransactional. Keep other writers out of the directory during export. Explicit application paths are independent of those directory conventions. Both relative and absolute `Path` arguments are accepted by the file-based API, and relative paths resolve from the calling JVM working directory. The core API accepts in-memory frames and logical source IDs. Native-video scratch files and executable discovery remain application services; CLI directory containment is not an operating-system sandbox. Media/export failures after replacement can still leave partial output.

### Scheduling, prepared binding, and editor details

An entry's local time is `outputTime-startTime`. Before start, skip the entry. After start, the activation curve is evaluated at local time, and zero activation omits the invocation. The renderer clock adds the occurrence's offset to that same local time. For example, start 2 s, offset .5 s and render time 2.25 s gives local .25 s, renderer .75 s. Activation is a typed parameter transformation, not a generic crossfade, so an effect's mode or rounded count may behave differently than an opacity interpolation. The explicit-step factory can construct a zero-strength invocation when called directly. Scheduling still omits it. Preview evaluation selects parameters across the first-to-last keyframe range independent of the fixed renderer clock. Fade factories construct two- or four-key curves. A zero-duration hold merges the boundary into one shared key with the outgoing interval's transition. Morph activation presets are guided conveniences (20% movement ramps), not a second evaluator. Burst and custom keyframes use the shared HOLD/LINEAR/SMOOTH evaluator. Changing a curve does not mutate other occurrences.

The prepared binding factory selects ordinary vs preparation-required renderers from the authoritative typed definition. Binding does not expose paths to core. An ordinary operation can render a single frame directly. A prepared operation needs an in-memory preparation request. A live mapped morph samples the current source under fixed prepared geometry. Fixed-image mode instead retains its captured source. Prefix preparation must use already bound earlier effects at the specified capture time, not the final stack. Event boundaries and media times are validated before fetching expensive frame data. Retained primitive memory estimates aggregate per prepared occurrence. Concurrent independent recipes have their own budgets.

Generation and regeneration sample a typed parameter record and store a renderer seed in each occurrence. The reflection reader is generic only over trusted parameter records, resolves current sibling-dependent guidance and invokes validated constructors. Failed edits do not enter history. Undo/redo restores immutable snapshots, not a reconstructed approximation from randomness. The guided builder uses the same typed constructors, and its independent artistic sweep uses normalized progress instead of simulating moving source time. Filesystem callbacks belong to Main. Recipe saving can happen before any media is chosen.

### Native media and presentation clock

`MediaSources.openVideoSource` probes dimensions and exact signed presentation ticks before decoding PNGs. Subtract first video tick then multiply by rational time base. Image sequence preflight computes each index/FPS timestamp and rejects nonfinite or nonincreasing values. Native variable-rate frames and image sequences share greatest-timestamp-at-or-before binary search. Avoid floor(t*fps) rounding at boundaries. Provider metadata is stable and scratch files owned by the media session. `ExportLimits.calculateFrameCount` includes zero and the exact final recipe time. `RecipeExporter.exportRecipeFrames` uses a single prepared runtime, writes numbered lossless PNG, optional GIF and labeled comparison. CFR native presentation uses one full frame period per saved sample, including exact-endpoint image. Its duration may exceed the recipe duration. MP4 uses H.264/YUV420p, pads odd dimensions by at most one pixel per axis, and loses alpha. MKV uses FFV1/BGRA lossless video. Both encode the same saved frames.

An artistic sweep holds renderer time fixed and evaluates the typed trajectory at normalized sample progress. A normal animation uses the source clock and renderer-local time, including temporal motion. Comparison variants have their own labeled resolved recipes. Preflight checks aggregate work before the CLI replaces output. The GIF adapter owns an ImageIO writer and stream, enforces equal dimensions, inserts the loop extension on the first frame and converts the requested frame period to integer centiseconds. GIF palette conversion and timing are approximate. The PNGs remain authoritative.

`NativeVideoEncoder.buildAudioGraph` aligns first source audio PTS with first displayed video timestamp (`asetpts=PTS−videoStart/TB`), uses a 48 kHz resample clock and pads missing source audio. Convert each pause boundary to nearest integer sample. If pause [.2,.4], play source samples 0..9599, generate 9600 zeros, resume source at sample 9600, not sample 19200. Use `atrim` sample indices, reset each chunk's PTS, and concatenate. The extra CFR tail is silent. Audio content is re-encoded (PCM for MKV, AAC for MP4). First audio track only, 1–8 channels using default layout for channel count, not bitstream copying or complete container preservation. The preflight limits the filter graph to 512 segments and checks the advertised video/audio encoders before output deletion. Tests cover mono, stereo and six-channel 5.1 audio, two pauses, nonzero video origin, and audio starting 0.2 seconds before or after video in both containers. Tests check channel identity and silence during gaps and pauses. Use the default channel layout for the source channel count. Secondary tracks, target-source audio, subtitles and arbitrary metadata are not retained. See official [FFmpeg filter documentation](https://ffmpeg.org/ffmpeg-filters.html) and [FFmpeg command documentation](https://ffmpeg.org/ffmpeg.html).

`FFmpegProcess.runCommand` passes individual arguments without a shell, closes stdin and drains combined stdout/stderr via a virtual-thread FutureTask, allowing the calling thread to wait interruptibly with a monotonic whole-command deadline (default 1800 seconds, `glitchlab.mediaTimeoutSeconds`). Output retention is bounded. Failure, timeout and interruption request forced process/descendant termination. The finally block requests forced termination for visible descendants and root and waits up to five seconds for the root, restoring interruption afterward. Forced termination is asynchronous. Detached descendants, unusual process-tree races and Windows behavior are not guaranteed. See Java 21 `Process` and `FutureTask` contracts. Install FFmpeg separately for native video workflows.

## Resource limits

Set positive JVM properties before `-jar`, for example `java -Dglitchlab.maxExportFrames=1000 -jar target/glitch-lab.jar`. Limits apply independently. Input images, temporary frames, scratch arrays and simultaneous renders all require additional space.

| Property | Default | Scope |
| --- | ---: | --- |
| `glitchlab.maxInputPixels` | 32,000,000 | Pixels per decoded source image |
| `glitchlab.maxEncodedInputBytes` | 134,217,728 | Bytes per encoded image or CLI recipe |
| `glitchlab.maxExportFrames` | 10,001 | Planned frame count |
| `glitchlab.maxExportPixels` | 2,000,000,000 | Aggregate pixel work within a checked export |
| `glitchlab.maxComparisonPixels` | 32,000,000 | Combined sheet and thumbnail pixels |
| `glitchlab.maxRetainedPreparationBytes` | 268,435,456 | Retained primitive arrays across a prepared recipe |
| `glitchlab.maxMorphTrajectoryCoordinates` | 32,000,000 | Float coordinates in one trajectory |
| `glitchlab.maxMorphOutputPixels` | 32,000,000 | Raster pixels per morph output |
| `glitchlab.mediaTimeoutSeconds` | 1,800 | Maximum wait per external media command |

For example, a 5,000 × 6,249 portrait requires 124,980,000 bytes for just one ARGB array. A decoded input, a provider snapshot and a result can coexist. Test large stacks with representative sources. If a limit is exceeded, reduce the frame rate, request fewer comparisons, shorten the duration or choose a smaller input. Increase a limit only after estimating heap and disk needs.

## Extending an effect

Follow [RGBSplitEffect](src/main/java/org/glitchlab/effects/RGBSplitEffect.java) through one change.

1. Give the parameter record a meaningful unit, finite range, constructor checks and `ParameterInfo` documentation. Treat Java record field and enum names as part of the JSON format.
2. Implement the pixel operation in a renderer that reads the input and owns the result. Use the shared coordinate and color helpers when their edge and alpha behavior match the intended effect.
3. Give the corresponding threshold class the recommended minimum, preferred and maximum settings. Add the typed definition and policy to [EffectCatalog](src/main/java/org/glitchlab/api/generation/EffectCatalog.java) and [EffectParameterPolicies](src/main/java/org/glitchlab/api/generation/EffectParameterPolicies.java). Define dependent field order, sampling, interpolation, activation and any preparation requirements. Confirm the automatic selection pool.
4. Verify ownership, alpha, edge behavior, identity settings, seeded replay, out-of-order seeks, regional masks and stack order. Compare manually selected, preferred and randomized settings. Check each JSON field through a round trip.
5. Inspect the generic console prompts and a comparison grid with a single controlled change. Update the settings table, formulas, references and Javadoc for all new methods and constructors.

## Verification

Run `mvn clean verify` at the root. Maven runs [FoundationCheck](src/test/java/org/glitchlab/FoundationCheck.java) in the verify phase. That suite covers renderer contracts, typed generation and schedules, JSON, prepared morphing, console workflows and filesystem protection. `mvn test` alone stops before this suite runs.

For additional native tests, install FFmpeg and FFprobe and build first. Run the next command from the project root. On Windows, replace classpath separators with semicolons.

```sh
java -Djava.awt.headless=true -cp "target/test-classes:target/classes:target/lib/*" org.glitchlab.app.NativeVideoCheck
```

The [native checks](src/test/java/org/glitchlab/app/NativeVideoCheck.java) exercise MKV and MP4, frame dimensions, timestamps, multiple pauses, mono, stereo and 5.1 audio. The [complete edition](README.md#examples) also has two independent API consumers and a file-based rendering example. The library tests use generated fixtures and leave the distributed samples untouched.
