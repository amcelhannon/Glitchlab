package org.glitchlab.api.generation;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeRenderer;
import java.util.concurrent.atomic.AtomicInteger;
import org.glitchlab.api.*;
import org.glitchlab.api.stack.*;
import org.glitchlab.internal.ImageSupport;

/** Tests typed binding independently of the future production Voronoi adapter. */
public final class PreparedRendererBindingCheck {
    /** Number of checked conditions in the current test run. */
    private static int assertions;

    /** Prevents instantiation of this executable test. */
    private PreparedRendererBindingCheck() { }

    /** Verifies ordinary renderer reuse and independent prepared occurrences.
     * @throws AssertionError if a required contract is violated
     */
    public static void run() {
        assertions = 0;
        var image = new BufferedImage(21, 17, BufferedImage.TYPE_INT_ARGB);
        var random = new java.util.Random(152);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) image.setRGB(x, y, random.nextInt());
        }
        for (var policy : EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> !candidate.getDefinition().requiresPreparation()).toList()) verifyOrdinaryBinding(policy, image);
        verifyPreparedBinding();
        System.out.printf("Prepared renderer binding checks passed: %d assertions%n", assertions);
    }

    /** Compares ordinary and bound execution with animated parameters and native activation.
     * @param <P> effect parameter type
     * @param policy existing ordinary effect policy
     * @param image source fixture, unchanged during execution
     */
    private static <P> void verifyOrdinaryBinding(EffectParameterPolicy<P> policy, BufferedImage image) {
        var definition = policy.getDefinition();
        check(!definition.requiresPreparation(), "ordinary definition must not require preparation");
        var trajectory = policy.createParameterTrajectory(81L, List.of(0.0, 2.0));
        var renderer = definition.getOrPrepareRenderer(trajectory.keyframes().getFirst().value(), null);
        check(renderer == definition.getOrdinaryRenderer(), "ordinary renderer reused");
        var entry = new EffectStackEntry<>(39L, .25, trajectory, new EffectRegion(0, 0, .8, 1),
                .5, ActivationCurve.createFadeInHoldFadeOut(0, .5, 1.5, 2));
        var stack = new EffectStack().addConfiguredEffect(entry);
        var bound = List.<BoundEffect<?>>of(new BoundEffect<>(entry, renderer));
        int[] before = readARGBPixels(image);
        for (double time : new double[]{3, .4, .5, .75, 1, 1.5, 2.25, .75}) {
            var ordinary = EffectStepFactory.createEffectStepsAtTime(stack, time);
            var prepared = EffectStepFactory.createBoundEffectStepsAtTime(bound, time);
            check(ordinary.equals(prepared), "same evaluated steps and renderer");
            check(Arrays.equals(readARGBPixels(EffectPipeline.apply(image, ordinary)),
                    readARGBPixels(EffectPipeline.apply(image, prepared))), "ordinary/bound pixel equality");
        }
        check(Arrays.equals(before, readARGBPixels(image)), "source independent");
    }

    /** Uses a noncommutative synthetic renderer to prove stack ordering and retained binding.
     * The fixture captures scalar values, not the caller's mutable reference images.
     */
    private static void verifyPreparedBinding() {
        var preparations = new AtomicInteger();
        var definition = EffectDefinition.<Integer>createPreparationDependentDefinition("PreparedFixture", Integer.class,
                (initial, inputs) -> {
                    preparations.incrementAndGet();
                    int factor = inputs.sourceReference().getRGB(0, 0) & 255;
                    int captured = (inputs.targetReference().getRGB(0, 0) & 255)
                            + initial + Math.toIntExact(inputs.preparationSeed());
                    return (input, parameters, context) -> {
                        var result = ImageSupport.createARGBCopy(input);
                        for (int y = 0; y < input.getHeight(); y++) {
                            for (int x = 0; x < input.getWidth(); x++) {
                                int v = (input.getRGB(x, y) & 255) * factor + captured + parameters;
                                result.setRGB(x, y, 0xff000000 | (v & 255));
                            }
                        }
                        return result;
                    };
                }, (initial, dimensions) -> new EffectDefinition.PreparationRequest("target", 0, 0, 0),
                (initial, candidate) -> true, resolver -> 1, List.of());
        var policy = new EffectParameterPolicy<>(definition, p -> p >= 0, (first, next) -> next,
                (first, next, fraction) -> (int)Math.round(first + (next - first) * fraction),
                (p, strength) -> (int)Math.round(p * strength), null);
        var first = new EffectStackEntry<>(1, 0, policy.createConstantTrajectory(2), EffectRegion.FULL_IMAGE);
        var second = new EffectStackEntry<>(2, 0, policy.createConstantTrajectory(3), new EffectRegion(0, 0, .5, 1),
                1, ActivationCurve.FULL_ACTIVATION);
        var sourceA = fixture(2); var targetA = fixture(5);
        var sourceB = fixture(3); var targetB = fixture(7);
        check(definition.requiresPreparation(), "prepared definition identifies its requirement");
        rejects(IllegalStateException.class, definition::getOrdinaryRenderer);
        rejects(NullPointerException.class, () -> definition.getOrPrepareRenderer(2, null));
        rejects(NullPointerException.class, () -> new PreparationInputs(null, targetA, 1));
        var a = definition.getOrPrepareRenderer(2, new PreparationInputs(sourceA, targetA, first.seed()));
        var b = definition.getOrPrepareRenderer(3, new PreparationInputs(sourceB, targetB, second.seed()));
        check(a != b && preparations.get() == 2, "independent prepared instances");
        sourceA.setRGB(0, 0, 0); targetB.setRGB(0, 0, 0);
        var bound = List.<BoundEffect<?>>of(new BoundEffect<>(first, a), new BoundEffect<>(second, b));
        var input = fixture(4);
        for (double time : new double[]{2, 0, 1, .99, 2, 0}) {
            var steps = EffectStepFactory.createBoundEffectStepsAtTime(bound, time);
            check(steps.size() == (time >= 1 ? 2 : 1), "scheduled activation and delayed start");
            check(steps.getFirst().effect() == a, "first renderer retained");
            if (time >= 1) check(steps.getLast().effect() == b, "second renderer retained");
            var result = EffectPipeline.apply(input, steps);
            // First = 4*2 + (5+2+1) + 2 = 18. Second = 18*3 + (7+3+2) + 3 = 69.
            check((result.getRGB(0, 0) & 255) == (time >= 1 ? 69 : 18), "ordered prepared execution");
            check((result.getRGB(1, 0) & 255) == 18, "region retains prior stage outside selected pixels");
            check((input.getRGB(0, 0) & 255) == 4 && result != input, "independent output");
        }
        check(preparations.get() == 2, "no per-frame preparation");
        rejects(IllegalArgumentException.class, () -> EffectStepFactory.createBoundEffectStepsAtTime(bound, -1));
        rejects(IllegalStateException.class, () -> EffectStepFactory.createEffectStepAtTime(first, 0));
        var nullBinding = EffectDefinition.<Integer>createPreparationDependentDefinition("NullFixture", Integer.class,
                (p, inputs) -> null,
                (initial, dimensions) -> new EffectDefinition.PreparationRequest("target", 0, 0, 0),
                (initial, candidate) -> true, resolver -> 1, List.of());
        rejects(NullPointerException.class, () -> nullBinding.getOrPrepareRenderer(1, new PreparationInputs(sourceA, targetA, 1)));
        // The normal coordinator needs no fixture-specific dispatch and binds each
        // occurrence exactly once. The second capture includes the first at time zero.
        var recipe = new Recipe("source", new EffectStack(List.of(first, second)), 2, List.of());
        var preparedRecipe = RecipeRenderer.prepareRecipeWithMemoryBudget(recipe,
                Map.of("source", FrameSource.fromStillImage(fixture(2)), "target", FrameSource.fromStillImage(fixture(5))), 0);
        check(preparations.get() == 4, "coordinator binds once per occurrence");
        for (double time : new double[]{2, 0, 1, .99, 2, 0}) {
            var result = preparedRecipe.renderFrameAtTime(time);
            check((result.getRGB(0, 0) & 255) == (time >= 1 ? 209 : 14), "coordinator prefix and seed");
            check((result.getRGB(1, 0) & 255) == 14, "coordinator region and ordering");
        }
        check(preparations.get() == 4, "coordinator does not rebind while rendering");
    }

    /** Creates a two-pixel opaque fixture with a known blue-channel value.
     * @param blue blue-channel value
     * @return independent two-pixel image
     */
    private static BufferedImage fixture(int blue) {
        var image = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xff000000 | blue);
        image.setRGB(1, 0, 0xff000000 | blue);
        return image;
    }

    /** Reads all packed pixels for exact comparisons.
     * @param image source image
     * @return row-major packed ARGB values
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Checks an expected exception without accepting a different failure.
     * @param type expected exception type
     * @param operation operation required to reject the input
     * @throws AssertionError if the operation does not throw the expected exception
     */
    private static void rejects(Class<? extends RuntimeException> type, Runnable operation) {
        try { operation.run(); }
        catch (RuntimeException ex) { check(type.isInstance(ex), "expected " + type.getSimpleName()); return; }
        throw new AssertionError("Expected " + type.getSimpleName());
    }

    /** Records and verifies one assertion.
     * @param condition required condition
     * @param message description of the checked contract
     * @throws AssertionError if the condition is false
     */
    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
