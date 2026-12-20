package org.glitchlab.app;

import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.SamplingPolicy;

import org.glitchlab.api.generation.EffectParameterPolicies;

import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.*;

import org.glitchlab.api.EffectStep;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.effects.*;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

/** Exercises real export and recipe round-trip using only temporary files. */
public final class ReviewCheck {
    /** Prevents instantiation of the regression suite.
     */
    private ReviewCheck() {}
    /** Checks typed editing, ordinary-effect sweeps and export.
     * @throws Exception if a regression operation fails unexpectedly
     */
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("glitch-review-check-");
        try {
            Path source = root.resolve("source.png");
            BufferedImage input = new BufferedImage(48, 32, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 32; y++) {
                for (int x = 0; x < 48; x++) {
                    input.setRGB(x, y, 0xff000000 | (x * 5 << 16) | (y * 7 << 8));
                }
            }
            ImageIO.write(input, "png", source.toFile());
            var experiment = allEffectSweep();
            verifyMidpoints(EffectStepFactory.createPreviewEffectSteps(experiment, 0, .5));
            verifyExportAndRecipeReuse(root, source, experiment);
            verifyInvalidBoolean();
            System.out.println("Recipe JSON, deterministic reuse, GIF and Boolean parsing passed");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
    /** Lists ordinary policies in authoritative catalog order for regression cases.
     * @return ordinary policies, excluding manual-only Voronoi
     */
    static List<EffectParameterPolicy<?>> ordinaryPolicies() {
        return EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(policy -> policy != EffectParameterPolicies.VORONOI_MORPH).toList();
    }

    /** Runs a compact input through the real console parser, not a test-only decoder.
     * @param parameterPolicy authoritative effect policy
     * @param answer explicit native field values in record order
     * @param <P> parameter type
     * @return validated parameter record
     */
    static <P> P readManualParameters(EffectParameterPolicy<P> parameterPolicy, String answer) {
        try (var scanner = new Scanner(answer + "\n")) {
            return new ConsoleInput(scanner).readParameterRecord(parameterPolicy.getDefinition().getParameterType(),
                    parameterPolicy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED));
        }
    }

    /** Encodes scalar fields of a test record in declaration order to exercise compact input.
     * @param value trusted flat parameter record
     * @return comma-separated native values
     */
    static String formatScalarRecord(Object value) {
        var fields = new ArrayList<String>();
        try {
            for (var component : value.getClass().getRecordComponents()) {
                Object field = component.getAccessor().invoke(value);
                fields.add(field instanceof Enum<?> choice ? choice.name() : field.toString());
            }
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot read test record", exception);
        }
        return String.join(",", fields);
    }

    /** Constructs a manual test occurrence using the live parameter decoder and the typed library API.
     * @param parameterPolicy authoritative policy
     * @param seed renderer seed
     * @param offset renderer time offset
     * @param start first native field values
     * @param end final native field values
     * @param region selected rendering region
     * @param <P> concrete parameter type
     * @return test occurrence spanning the supplied endpoints
     */
    static <P> EffectStackEntry<P> createManualEntry(EffectParameterPolicy<P> parameterPolicy, long seed, double offset,
            List<String> start, List<String> end, EffectRegion region) {
        P first = readManualParameters(parameterPolicy, String.join(",", start));
        P last = readManualParameters(parameterPolicy, String.join(",", end));
        var trajectory = first.equals(last) ? parameterPolicy.createConstantTrajectory(first)
                : parameterPolicy.createParameterTrajectory(List.of(
                        new Keyframe<>(0, first, InterpolationMode.LINEAR),
                        new Keyframe<>(1, last, InterpolationMode.LINEAR)));
        return new EffectStackEntry<>(seed, offset, trajectory, region);
    }

    /** Constructs a sweep spanning the ordinary effects.
     * @return ordered typed trajectories
     */
    private static EffectStack allEffectSweep() {
        var scanlines = createManualEntry(EffectParameterPolicies.SCANLINES, 99, .1,
                List.of("8", ".4", Double.toString(50.0/255), "true", "true"),
                List.of("8", ".7", Double.toString(100.0/255), "true", "true"), new org.glitchlab.api.EffectRegion(.1,.2,.9,.8));
        var noise = createManualEntry(EffectParameterPolicies.NOISE, 10, .2,
                List.of("10", ".3", Double.toString(25.0/255), "false", ".35"), List.of("10", ".3", Double.toString(25.0/255), "true", "1"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var tear = createManualEntry(EffectParameterPolicies.HORIZONTAL_TEAR, 23, .4,
                List.of("30", ".1", ".03", ".05", "DECREASING"), List.of("30", ".2", ".10", ".50", "INCREASING"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var rgb = createManualEntry(EffectParameterPolicies.RGB_SPLIT, 55, .2,
                List.of(".01", "0"), List.of(".05", "90"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var dead = createManualEntry(EffectParameterPolicies.DEAD_PIXEL, 78, .2,
                List.of(".001", "0", "1", "BLACK"), List.of(".009", "4", "5", "MIXED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var block = createManualEntry(EffectParameterPolicies.BLOCK_CORRUPTION, 4172, .5,
                List.of(".05", ".1", ".05", "DISPLACEMENT"), List.of(".15", ".5", ".3", "MIXED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var vhs = createManualEntry(EffectParameterPolicies.VHS_ROLL, 42, .2,
                List.of(".1", ".03", ".5", "SHARP"), List.of(".5", ".25", "-.5", "TAPERED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var jitter = createManualEntry(EffectParameterPolicies.JITTER, 72, .2,
                List.of(".01", "2", "HORIZONTAL"), List.of(".08", "8", "WRAPPED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var dropout = createManualEntry(EffectParameterPolicies.SIGNAL_DROPOUT, 80, .2,
                List.of(".025", ".15", ".35", "DARK"), List.of(".20", ".75", "1", "MIXED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var smear = createManualEntry(EffectParameterPolicies.CHROMATIC_SMEAR, 81, .2,
                List.of(".03", ".35", "RIGHT"), List.of(".18", "1", "BIDIRECTIONAL"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var sort = createManualEntry(EffectParameterPolicies.PIXEL_SORT, 82, .2,
                List.of("HORIZONTAL", "LUMA", "ASCENDING", ".25", ".75", ".1", ".25", "1"),
                List.of("VERTICAL", "HUE", "DESCENDING", "0", "1", "1", "1", "1"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var depth = createManualEntry(EffectParameterPolicies.BIT_DEPTH_REDUCTION, 83, .2,
                List.of("6", "RGB", "false"), List.of("2", "LUMA", "true"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var chroma = createManualEntry(EffectParameterPolicies.CHROMA_SUBSAMPLING, 84, .2,
                List.of(".01", "0", ".5", "SHARP"), List.of(".10", ".10", "1", "INTERPOLATED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var wave = createManualEntry(EffectParameterPolicies.WAVE_DISTORTION, 85, .2,
                List.of(".02", "1", ".5", "HORIZONTAL", "RETAINED"), List.of(".12", "6", "-.5", "BOTH", "WRAPPED"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        var compression = createManualEntry(EffectParameterPolicies.COMPRESSION_ARTIFACT, 86, .2,
                List.of(".02", ".1", "FULL_COLOR"), List.of(".08", "1", "LUMA_ONLY"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        return new EffectStack(List.of(scanlines, noise, tear, rgb, dead, block, vhs, jitter, dropout, smear, sort, depth, chroma, wave, compression));
    }

    /** Checks interpolated parameter values at the middle of the sweep.
     * @param midpoint evaluated steps
     */
    private static void verifyMidpoints(List<EffectStep<?>> midpoint) {
        var compressionMid = (CompressionArtifactEffect.Parameters) midpoint.get(14).parameters();
        if (Math.abs(compressionMid.blockSizeFraction() - .05) > 1e-12 || compressionMid.severity() != .55
                || compressionMid.mode() != CompressionArtifactEffect.Mode.LUMA_ONLY)
            throw new AssertionError("Compression interpolation");
        var waveMid = (WaveDistortionEffect.Parameters) midpoint.get(13).parameters();
        if (Math.abs(waveMid.amplitudeFraction() - .07) > 1e-12 || waveMid.spatialCycles() != 3.5
                || waveMid.temporalFrequencyHz() != 0 || waveMid.axis() != WaveDistortionEffect.Axis.BOTH
                || waveMid.edgeBehavior() != WaveDistortionEffect.EdgeBehavior.WRAPPED)
            throw new AssertionError("Wave interpolation");
        var chromaMid = (ChromaSubsamplingEffect.Parameters) midpoint.get(12).parameters();
        if (Math.abs(chromaMid.horizontalSpacingFraction() - .055) > 1e-12 || chromaMid.verticalSpacingFraction() != .05
                || chromaMid.strength() != .75 || chromaMid.mode() != ChromaSubsamplingEffect.Mode.INTERPOLATED)
            throw new AssertionError("Chroma interpolation");
        var depthMid = (BitDepthReductionEffect.Parameters) midpoint.get(11).parameters();
        if (depthMid.bitsPerComponent() != 4 || depthMid.mode() != BitDepthReductionEffect.Mode.LUMA
                || !depthMid.dither()) throw new AssertionError("Bit depth interpolation");
        var sortMid = (PixelSortEffect.Parameters) midpoint.get(10).parameters();
        if (sortMid.axis() != PixelSortEffect.Axis.VERTICAL
                || sortMid.metric() != PixelSortEffect.Metric.HUE
                || sortMid.order() != PixelSortEffect.Order.DESCENDING
                || sortMid.maxRunFraction() != .55 || sortMid.runActivationProbability() != .625)
            throw new AssertionError("Pixel sort interpolation");
        var smearMid = (ChromaticSmearEffect.Parameters) midpoint.get(9).parameters();
        if (Math.abs(smearMid.lengthFraction() - .105) > 1e-12 || Math.abs(smearMid.strength() - .675) > 1e-12
                || smearMid.direction() != ChromaticSmearEffect.Direction.BIDIRECTIONAL) throw new AssertionError("Smear interpolation");
        var dropoutMid = (SignalDropoutEffect.Parameters) midpoint.get(8).parameters();
        if (Math.abs(dropoutMid.bandActivationProbability() - .45) > 1e-12 || Math.abs(dropoutMid.strength() - .675) > 1e-12
                || dropoutMid.mode() != SignalDropoutEffect.Mode.MIXED) throw new AssertionError("Dropout interpolation");
        var jitterMid = (JitterEffect.Parameters) midpoint.get(7).parameters();
        if (Math.abs(jitterMid.maxShiftFraction() - .045) > 1e-12 || jitterMid.frequencyHz() != 5
                || jitterMid.mode() != JitterEffect.Mode.WRAPPED) throw new AssertionError("Jitter interpolation");
        var vhsMid = (VHSRollEffect.Parameters) midpoint.get(6).parameters();
        if (Math.abs(vhsMid.bandHeightFraction() - .3) > 1e-12 || vhsMid.rollCyclesPerSecond() != 0
                || vhsMid.edgeShape() != VHSRollEffect.EdgeShape.TAPERED) throw new AssertionError("VHS interpolation");
        var blockMid = (BlockCorruptionEffect.Parameters) midpoint.get(5).parameters();
        if (Math.abs(blockMid.blockActivationProbability() - .3) > 1e-12 || blockMid.mode() != BlockCorruptionEffect.Mode.MIXED)
            throw new AssertionError("Block corruption interpolation");
        var deadMid = (DeadPixelEffect.Parameters) midpoint.get(4).parameters();
        if (Math.abs(deadMid.pixelDamageProbability() - .005) > 1e-12 || deadMid.damagedRows() != 2
                || deadMid.damagedColumns() != 3 || deadMid.colorMode() != DeadPixelEffect.ColorMode.MIXED)
            throw new AssertionError("Dead pixel interpolation");
        var rgbMid = (RGBSplitEffect.Parameters) midpoint.get(3).parameters();
        if (Math.abs(rgbMid.shiftFraction() - .03) > 1e-12 || rgbMid.directionDegrees() != 45) throw new AssertionError("RGB interpolation");
        var tearMid = (HorizontalTearEffect.Parameters) midpoint.get(2).parameters();
        if (Math.abs(tearMid.maxTearHeightFraction() - .275) > 1e-12 || tearMid.displacementProfile() != HorizontalTearEffect.DisplacementProfile.INCREASING) throw new AssertionError("Tear height interpolation");
        var mid = (NoiseEffect.Parameters) midpoint.get(1).parameters();
        if (Math.abs(mid.blendStrength() - .675) > 1e-12) throw new AssertionError("Blend interpolation");
        var scanMid = (ScanLineEffect.Parameters) midpoint.getFirst().parameters();
        if (Math.abs(scanMid.darkness() - 75.0/255) > 1e-12 || Math.abs(scanMid.thicknessFraction() - .55) > 1e-12)
            throw new AssertionError("Scanline interpolation");
    }

    /** Checks exported frames and reuse of serialized configuration.
     * @param root temporary directory
     * @param source input image
     * @param experiment configured effect stack
     * @throws Exception if export or decoding fails
     */
    private static void verifyExportAndRecipeReuse(Path root, Path source, EffectStack experiment) throws Exception {
        var recipe = new Recipe("source", experiment, .25, List.of());
        var sources = Map.of("source", MediaSources.openFrameSource(source, 0));
        Path output = RecipeExporter.exportRecipe(recipe, sources, 12, true, root.resolve("export"));
        var loaded = RecipeJsonCodec.decodeRecipe(Files.readString(output.resolve("recipe.json")));
        if (!loaded.equals(recipe)) throw new AssertionError("Manual region/parameter round trip");
        Path replay = RecipeExporter.exportRecipe(loaded, sources, 12, false, root.resolve("repeated"));
        for (int i = 0; i < 4; i++) {
            String file = "frame-%06d.png".formatted(i);
            if (Files.mismatch(output.resolve(file), replay.resolve(file)) != -1) throw new AssertionError("Replay differs");
        }
        for (String file : List.of("comparison.png", "original.png")) {
            if (Files.mismatch(output.resolve(file), replay.resolve(file)) != -1)
                throw new AssertionError("Comparison replay differs: " + file);
        }
        var reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (var stream = ImageIO.createImageInputStream(output.resolve("preview.gif").toFile())) {
            reader.setInput(stream);
            if (reader.getNumImages(true) != 4) throw new AssertionError("GIF frames missing");
        } finally { reader.dispose(); }
    }

    /** Requires rejection of malformed Boolean input.
     */
    private static void verifyInvalidBoolean() {
        try {
            createManualEntry(EffectParameterPolicies.NOISE, 1, 0,
                    List.of("10", ".5", Double.toString(25.0/255), "invalid", ".65"), List.of("10", ".5", Double.toString(25.0/255), "false", ".65"), org.glitchlab.api.EffectRegion.FULL_IMAGE);
            throw new AssertionError("Invalid Boolean accepted");
        } catch (IllegalArgumentException expected) { /* Correct rejection. */ }
    }
}
