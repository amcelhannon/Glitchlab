package org.glitchlab.api.recipe;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.PreparationInputs;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphEffect.ContentMode;
import org.glitchlab.api.morph.VoronoiMorphEffect.MorphConfiguration;
import org.glitchlab.api.morph.VoronoiMorphEffect.Parameters;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.stack.BoundEffect;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.api.stack.EffectStepFactory;
import org.glitchlab.effects.RGBSplitEffect;

/** Verifies actual coordinator ownership, scheduling, reference resolution and preparation limits. */
public final class RecipePreparationCheck {
    /** Successful assertions, updated only by the test driver. */
    private static int assertions;

    /** Prevents construction of this test utility. */
    private RecipePreparationCheck() { }

    /** Runs coordinator regressions, including concurrent seek tests.
     * @throws Exception if a concurrent rendering task fails
     */
    public static void run() throws Exception {
        assertions = 0;
        verifySourcePlaybackSchedule();
        verifyStillImageAndOrdinaryEffectRendering();
        verifyVoronoiRecipePreparation();
        verifyRejectedRequests();
        System.out.printf("RecipePreparationCheck: %d assertions passed%n", assertions);
    }

    /** Checks exact pause boundaries, adjacent pauses, full pauses and continuous playback. */
    private static void verifySourcePlaybackSchedule() {
        var stack = new EffectStack();
        var recipe = new Recipe("source", stack, 8, List.of(
                new Recipe.SourcePause(1, 3), new Recipe.SourcePause(4, 5), new Recipe.SourcePause(5, 6)));
        double[][] samples = {
                {0, 0}, {.5, .5}, {1, 1}, {2, 1}, {3, 1}, {3.5, 1.5},
                {4, 2}, {4.5, 2}, {5, 2}, {5.5, 2}, {6, 2}, {7, 3}, {8, 4}
        };
        for (double[] sample : samples) {
            assertCondition(recipe.calculateSourceTimeAtOutputTime(sample[0]) == sample[1],
                    "pause schedule at output time " + sample[0]);
        }
        var continuous = new Recipe("source", stack, 8, List.of());
        for (double[] sample : samples) {
            assertCondition(continuous.calculateSourceTimeAtOutputTime(sample[0]) == sample[0],
                    "continuous schedule at output time " + sample[0]);
        }
        var fullyPaused = new Recipe("source", stack, 4, List.of(new Recipe.SourcePause(0, 4)));
        assertCondition(fullyPaused.calculateSourceTimeAtOutputTime(0) == 0
                && fullyPaused.calculateSourceTimeAtOutputTime(4) == 0, "fully paused");
        // Compare independently computed overlap lengths on a binary-exact time lattice.
        for (int i = 0; i <= 128; i++) {
            double time = i / 16.0;
            double paused = Math.max(0, Math.min(time, 3) - 1) + Math.max(0, Math.min(time, 6) - 4);
            assertCondition(recipe.calculateSourceTimeAtOutputTime(time) == time - paused, "independent elapsed overlap reference");
        }
        for (double invalid : new double[] {-1, 8.01, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects(IllegalArgumentException.class, () -> recipe.calculateSourceTimeAtOutputTime(invalid));
        }
        rejects(IllegalArgumentException.class, () -> new Recipe(
                "source", stack, 1, List.of(new Recipe.SourcePause(0, 2))));
        rejects(IllegalArgumentException.class, () -> new Recipe("source", stack, 8,
                List.of(new Recipe.SourcePause(2, 4), new Recipe.SourcePause(3, 5))));
        rejects(IllegalArgumentException.class, () -> new Recipe("source", stack, 8,
                List.of(new Recipe.SourcePause(4, 5), new Recipe.SourcePause(1, 2))));
        rejects(IllegalArgumentException.class, () -> new Recipe.SourcePause(1, 1));
    }

    /** Tests still ownership, no-effect fast path, media endpoints and all ordinary policies. */
    private static void verifyStillImageAndOrdinaryEffectRendering() {
        var original = createTestImage(11, 7, 0);
        var still = FrameSource.fromStillImage(original);
        original.setRGB(0, 0, 0);
        var first = still.frameAt(0);
        first.setRGB(0, 0, 0);
        assertImagesEqual(still.frameAt(0), createTestImage(11, 7, 0), "still snapshot independence");
        rejects(IllegalArgumentException.class, () -> still.frameAt(1));
        var empty = new Recipe("still", new EffectStack(), 3, List.of());
        var prepared = RecipeRenderer.prepareRecipeWithMemoryBudget(empty, Map.of("still", still), 0);
        assertCondition(prepared.getRecipe() == empty && prepared.getRetainedPreparationBytes() == 0, "empty runtime");
        assertImagesEqual(prepared.renderFrameAtTime(3), createTestImage(11, 7, 0), "animated still uses media zero");
        prepared.renderFirstFrame().setRGB(0, 0, 0);
        assertImagesEqual(prepared.renderFirstFrame(), createTestImage(11, 7, 0), "empty output ownership");
        var borrowedStill = new ReusedSource(11, 7, 0, 0);
        var borrowedRuntime = RecipeRenderer.prepareRecipe(empty, Map.of("still", borrowedStill));
        BufferedImage borrowedResult = borrowedRuntime.renderFirstFrame();
        borrowedResult.setRGB(0, 0, 0);
        assertImagesEqual(borrowedStill.buffer, createTestImage(11, 7, 0),
                "zero-duration custom provider retains its own mutable buffer");
        assertImagesEqual(borrowedRuntime.renderFrameAtTime(3), createTestImage(11, 7, 0),
                "zero-duration borrowed provider output remains independent");
        assertCondition(borrowedStill.times.equals(List.of(0.0, 0.0)),
                "custom still provider is always sampled at media time zero");
        for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
            if (!policy.getDefinition().requiresPreparation()) {
                verifyOrdinaryPolicy(policy, still);
            }
        }
        var source = new ReusedSource(11, 7, 2, 0);
        var endpoint = RecipeRenderer.prepareRecipe(new Recipe("source", new EffectStack(), 3,
                List.of(new Recipe.SourcePause(1, 2))), Map.of("source", source));
        assertImagesEqual(endpoint.renderFrameAtTime(3), createTestImage(11, 7, 32), "exact media endpoint");
        assertCondition(source.times.equals(List.of(2.0)), "only endpoint retrieved");
    }

    /** Compares one ordinary effect with the preexisting stack execution path.
     * @param <P> ordinary effect parameter type
     * @param policy ordinary effect policy
     * @param still stable still provider
     */
    private static <P> void verifyOrdinaryPolicy(EffectParameterPolicy<P> policy, FrameSource still) {
        var entry = new EffectStackEntry<>(37, .25, policy.createParameterTrajectory(91, List.of(0.0, 2.0)),
                new EffectRegion(0, 0, .75, 1));
        var stack = new EffectStack(List.of(entry));
        var recipe = new Recipe("still", stack, 2, List.of());
        var prepared = RecipeRenderer.prepareRecipeWithMemoryBudget(recipe, Map.of("still", still), 0);
        for (double time : new double[] {2, 0, .25, 1, 1.75, 0}) {
            assertImagesEqual(prepared.renderFrameAtTime(time), EffectPipeline.apply(still.frameAt(0),
                    EffectStepFactory.createEffectStepsAtTime(stack, time)), "ordinary recipe parity");
        }
    }

    /**
     * Builds manual independent bindings with explicit prefix captures, then compares
     * the public coordinator's results for paused playback and two overlapping morphs.
     * The main provider is also the first target, deliberately reusing its image buffer.
     * @throws Exception if a concurrent seek fails
     */
    private static void verifyVoronoiRecipePreparation() throws Exception {
        var source = new ReusedSource(11, 7, 4, 0);
        var target = new ReusedSource(8, 9, 4, 100);
        var settings = new VoronoiMorphParameters(24, VoronoiMorphParameters.Fit.CENTER_CROP,
                VoronoiMorphParameters.Strategy.HYBRID, .3, 2, 1, 1.5, .6);
        var fixed = new MorphConfiguration(settings,"source", 3, 2, ContentMode.FIXED_IMAGE);
        var live = new MorphConfiguration(settings,"target", 2.5, 3.5, ContentMode.LIVE_MAPPING);
        var splitPolicy = EffectParameterPolicies.RGB_SPLIT;
        var morphPolicy = EffectParameterPolicies.VORONOI_MORPH;
        var split = new EffectStackEntry<>(9, 0,
                splitPolicy.createConstantTrajectory(new RGBSplitEffect.Parameters(.2, 0)),
                EffectRegion.FULL_IMAGE);
        var fixedEntry = new EffectStackEntry<>(17, 0, morphPolicy.createParameterTrajectory(List.of(
                new Keyframe<>(0, new Parameters(fixed, 0), InterpolationMode.LINEAR),
                new Keyframe<>(3, new Parameters(fixed, 1), InterpolationMode.HOLD))), EffectRegion.FULL_IMAGE, 1,
                ActivationCurve.FULL_ACTIVATION);
        var liveEntry = new EffectStackEntry<>(19, 0,
                morphPolicy.createConstantTrajectory(new Parameters(live, .73)),
                new EffectRegion(0, 0, .5, 1), 2, ActivationCurve.FULL_ACTIVATION);
        // A later ordinary effect is active at both capture times but must not affect either boundPrefix.
        var suffix = new EffectStackEntry<>(31, 0,
                splitPolicy.createConstantTrajectory(new RGBSplitEffect.Parameters(.35, 90)),
                EffectRegion.FULL_IMAGE);
        var stack = new EffectStack(List.of(split, fixedEntry, liveEntry, suffix));
        var recipe = new Recipe("source", stack, 6, List.of(new Recipe.SourcePause(1, 3)));
        var sourceProviders = new HashMap<String, FrameSource>();
        sourceProviders.put("source", source);
        sourceProviders.put("target", target);
        // Grid 6 x 3 for 11 x 7 with budget 24. Per cell: 2*121 floats plus two ints.
        long expectedBytes = 2L * 6 * 3 * (2L * 121 * Float.BYTES + 2L * Integer.BYTES);
        rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipeWithMemoryBudget(
                recipe, sourceProviders, expectedBytes - 1));
        assertCondition(source.times.isEmpty() && target.times.isEmpty(), "aggregate rejection before any retrieval");
        var prepared = RecipeRenderer.prepareRecipeWithMemoryBudget(recipe, sourceProviders, expectedBytes);
        assertCondition(prepared.getRetainedPreparationBytes() == expectedBytes,"exact retained primitive array bytes");
        assertCondition(source.times.equals(List.of(1.0, 3.0, 1.5)),
                "capture uses paused source; same-provider target uses its direct media clock");
        assertCondition(target.times.equals(List.of(2.5)), "target uses direct media clock");
        sourceProviders.clear(); // runtime does not depend on map or target provider after preparation.

        var splitRenderer = splitPolicy.getDefinition().getOrdinaryRenderer();
        var boundPrefix = new ArrayList<BoundEffect<?>>();
        boundPrefix.add(new BoundEffect<>(split, splitRenderer));
        var fixedSourceCapture = EffectPipeline.apply(createTestImage(11, 7, 16),
                EffectStepFactory.createBoundEffectStepsAtTime(boundPrefix, 2));
        var fixedRenderer = VoronoiMorphEffect.prepareMorphEffect(fixedEntry.trajectory().keyframes().getFirst().value(),
                new PreparationInputs(fixedSourceCapture, createTestImage(11, 7, 48), 17));
        boundPrefix.add(new BoundEffect<>(fixedEntry, fixedRenderer));
        var liveSourceCapture = EffectPipeline.apply(createTestImage(11, 7, 24),
                EffectStepFactory.createBoundEffectStepsAtTime(boundPrefix, 3.5));
        var liveRenderer = VoronoiMorphEffect.prepareMorphEffect(new Parameters(live, .73),
                new PreparationInputs(liveSourceCapture, createTestImage(8, 9, 140), 19));
        boundPrefix.add(new BoundEffect<>(liveEntry, liveRenderer));
        boundPrefix.add(new BoundEffect<>(suffix, splitRenderer));
        double[][] samples = {{6, 4}, {0, 0}, {3.5, 1.5}, {2, 1}, {1, 1}, {3, 1}, {4, 2}, {.5, .5}, {6, 4}};
        for (double[] sample : samples) {
            var expected = EffectPipeline.apply(createTestImage(11, 7, (int)(sample[1] * 16)),
                    EffectStepFactory.createBoundEffectStepsAtTime(boundPrefix, sample[0]));
            assertImagesEqual(prepared.renderFrameAtTime(sample[0]), expected,"manual prefix reference parity");
        }
        assertCondition(target.times.size() == 1,"target never fetched again");
        // Ensure concurrent calls cannot race a provider's reused buffer during snapshotting.
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Future<BufferedImage>>();
            for (int i = 0; i < 36; i++) {
                double outputTime = samples[i % samples.length][0];
                tasks.add(pool.submit(() -> prepared.renderFrameAtTime(outputTime)));
            }
            for (int i = 0; i < tasks.size(); i++) {
                var sample = samples[i % samples.length];
                var expected = EffectPipeline.apply(createTestImage(11, 7, (int) (sample[1] * 16)),
                        EffectStepFactory.createBoundEffectStepsAtTime(boundPrefix, sample[0]));
                assertImagesEqual(tasks.get(i).get(), expected, "concurrent reused buffer parity");
            }
        }
        prepared.renderFrameAtTime(3).setRGB(0, 0, 0);
        assertImagesEqual(prepared.renderFrameAtTime(3), EffectPipeline.apply(createTestImage(11, 7, 16),
                EffectStepFactory.createBoundEffectStepsAtTime(boundPrefix, 3)), "render result is independently owned");
    }

    /** Checks invalid sourceProviders, missing references, out-of-range clocks and bad payload limits. */
    private static void verifyRejectedRequests() {
        var source = new ReusedSource(4, 4, 2, 0);
        var stack = new EffectStack();
        var recipe = new Recipe("source", stack, 1, List.of());
        rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipe(recipe, Map.of()));
        rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipe(
                new Recipe("source", stack, 3, List.of()), Map.of("source", source)));
        rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipeWithMemoryBudget(
                recipe, Map.of("source", source), -1));
        for (double[] times : new double[][] {{0, 2}, {3, 0}, {0, 0}}) {
            var configuration = new MorphConfiguration(VoronoiMorphParameters.defaults(), "target", times[0], times[1], ContentMode.FIXED_IMAGE);
            var morph = new EffectStackEntry<>(1, 0,
                    EffectParameterPolicies.VORONOI_MORPH.createConstantTrajectory(new Parameters(configuration, 0)),
                    EffectRegion.FULL_IMAGE);
            var configured = new Recipe("source", new EffectStack(List.of(morph)), 1, List.of());
            Map<String, FrameSource> sourceProviders = times[0] == 0 && times[1] == 0
                    ? Map.of("source", source) : Map.of("source", source, "target", source);
            rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipe(configured, sourceProviders));
        }
        assertCondition(source.times.isEmpty(), "invalid preflight never reads frames");
        var invalid = new ReusedSource(4, 4, Double.NaN, 0);
        rejects(IllegalArgumentException.class, () -> RecipeRenderer.prepareRecipe(recipe, Map.of("source", invalid)));
        var wrongDimensions = new ReusedSource(4, 4, 2, 0) {
            /** @return deliberately inconsistent declared width */
            @Override public int width() { return 5; }
        };
        var prepared = RecipeRenderer.prepareRecipe(recipe, Map.of("source", wrongDimensions));
        rejects(IllegalStateException.class, prepared::renderFirstFrame);
        rejects(IllegalArgumentException.class, () -> prepared.renderFrameAtTime(2));
    }

    /** Generates deterministic transparent and opaque content for each requested media sample.
     * @param width image width
     * @param height image height
     * @param salt sample-dependent color offset
     * @return independently allocated image
     */
    private static BufferedImage createTestImage(int width, int height, int salt) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int alpha = (x * 23 + y * 7 + salt) & 255;
                int red = (x * 19 + salt) & 255;
                int green = (y * 31 + salt * 3) & 255;
                int blue = (x * 13 + y * 17 + salt * 5) & 255;
                image.setRGB(x, y, (alpha << 24) | (red << 16) | (green << 8) | blue);
            }
        }
        return image;
    }

    /** A stable time-indexed provider that overwrites its previous mutable image on every request. */
    private static class ReusedSource implements FrameSource {
        /** Shared mutable image returned on every request. */
        private final BufferedImage buffer;
        /** Declared finite media duration, or invalid value for a negative test. */
        private final double duration;
        /** Provider-specific color offset. */
        private final int salt;
        /** Retrieval trace; accessed after synchronous calls or completed concurrent tasks. */
        private final List<Double> times = new ArrayList<>();
        /** Creates one reusable buffer.
         * @param width buffer width
         * @param height buffer height
         * @param duration declared media duration
         * @param salt provider-specific offset
         */
        ReusedSource(int width, int height, double duration, int salt) {
            buffer = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            this.duration = duration;
            this.salt = salt;
        }
        /** @return declared frame width */
        @Override public int width() { return buffer.getWidth(); }
        /** @return declared frame height */
        @Override public int height() { return buffer.getHeight(); }
        /** @return declared media duration */
        @Override public double durationSeconds() { return duration; }
        /** Overwrites the shared buffer with deterministic requested content.
         * @param mediaTimeSeconds requested media sample
         * @return shared mutable buffer, protected by the caller's provider lock
         */
        @Override public BufferedImage frameAt(double mediaTimeSeconds) {
            if (!Thread.holdsLock(this)) {
                throw new AssertionError("Provider must be locked during retrieval");
            }
            times.add(mediaTimeSeconds);
            var frame = createTestImage(buffer.getWidth(), buffer.getHeight(), salt+(int)(mediaTimeSeconds * 16));
            buffer.setRGB(0, 0, buffer.getWidth(), buffer.getHeight(), readARGBPixels(frame), 0, buffer.getWidth());
            return buffer;
        }
    }

    /** Reads all pixels without exposing mutable raster storage.
     * @param image image to read
     * @return packed ARGB copy
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }
    /** Compares dimensions and exact pixel values.
     * @param actual tested output
     * @param expected reference output
     * @param message assertion description
     */
    private static void assertImagesEqual(BufferedImage actual, BufferedImage expected, String message) {
        assertCondition(actual.getWidth() == expected.getWidth() && actual.getHeight() == expected.getHeight()
                && Arrays.equals(readARGBPixels(actual), readARGBPixels(expected)), message);
    }
    /** Checks a condition and increments the successful assertion count.
     * @param condition assertion condition
     * @param message failure description
     */
    private static void assertCondition(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
        assertions++;
    }
    /** Requires a particular exception type.
     * @param type expected exception class
     * @param action operation expected to fail
     */
    private static void rejects(Class<? extends RuntimeException> type, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            assertCondition(type.isInstance(exception), "unexpected exception: " + exception);
            return;
        }
        throw new AssertionError("Expected rejection: "+type.getSimpleName());
    }
}
