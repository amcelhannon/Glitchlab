package org.glitchlab.api.generation;

import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.generation.EffectStackRecommendations.CountRecommendation;
import org.glitchlab.api.generation.EffectStackRecommendations.Intensity;
import org.glitchlab.api.generation.EffectStackRecommendations.OrderPreference;

/** Tests opt-in morph sampling and non-enforcing stack recommendations. */
public final class GenerationPolicyCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Prevents instantiation of this test utility. */
    private GenerationPolicyCheck() { }

    /** Runs the policy checks and prints the assertion count. */
    public static void run() {
        assertions = 0;
        checkMorphSampling();
        checkStackRecommendations();
        System.out.println("GenerationPolicyCheck: " + assertions + " assertions passed.");
    }

    /** Checks numeric sampling, seed replay and preservation of other settings. */
    private static void checkMorphSampling() {
        var base = new VoronoiMorphParameters(53, VoronoiMorphParameters.Fit.PAD,
                VoronoiMorphParameters.Strategy.COLOR_SCARCITY, .83, 0, .7, .2, 1.9);
        for (var policy : SamplingPolicy.values()) {
            for (int index = 0; index < 1024; index++) {
                long seed = index * 99991L - 7;
                var result = VoronoiMorphSampling.createParametersWithSampledProximity(base, seed, new SamplingOptions(policy, 0));
                check(Math.abs(result.proximity() - referenceProximity(seed, policy)) <= 1e-15, "numeric proximity sample");
                check(result.proximity() >= 0 && result.proximity() <= .25, "approved range");
                check(result.equals(new VoronoiMorphParameters(base.cellBudget(), base.fit(),
                        base.strategy(), result.proximity(), base.swapsPerCell(), base.attraction(),
                        base.repulsion(), base.alignment())), "other settings preserved");
                check(result.equals(VoronoiMorphSampling.createParametersWithSampledProximity(base, seed,
                        new SamplingOptions(policy, 1))), "seed replay and irrelevant categorical option");
            }
        }
        check(base.proximity() == .83, "base unchanged");
        rejects(NullPointerException.class, () -> VoronoiMorphSampling.createParametersWithSampledProximity(null, 0, SamplingOptions.defaults()));
        rejects(NullPointerException.class, () -> VoronoiMorphSampling.createParametersWithSampledProximity(base, 0, null));
    }

    /**
     * Evaluates proximity independently using normalized triangular quantiles.
     * @param seed numeric random seed
     * @param policy selected sampling policy
     * @return reference proximity weight
     */
    private static double referenceProximity(long seed, SamplingPolicy policy) {
        double quantile = new Random(seed).nextDouble();
        // Approved endpoints 0 and 0.25; normalized preferred location is 0.1.
        return switch (policy) {
            case EXACT_PREFERRED -> .025;
            case UNIFORM -> .25 * quantile;
            case PREFERRED -> .25 * (quantile < .1 ? Math.sqrt(.1 * quantile)
                    : 1 - Math.sqrt(.9 * (1 - quantile)));
        };
    }

    /** Checks each approved count and order pair, immutability, and record validity. */
    private static void checkStackRecommendations() {
        int[][] ranges = {{1, 2}, {2, 3}, {4, 6}};
        for (int i = 0; i < ranges.length; i++) {
            var result = EffectStackRecommendations.recommendedSimultaneousEffectCount(Intensity.values()[i]);
            check(result.minimum().orElseThrow() == ranges[i][0], "recommended minimum");
            check(result.maximum().orElseThrow() == ranges[i][1], "recommended maximum");
        }
        var extreme = EffectStackRecommendations.recommendedSimultaneousEffectCount(Intensity.EXTREME);
        check(extreme.minimum().isEmpty() && extreme.maximum().isEmpty(), "no extreme recommendation");
        var pairs = EffectStackRecommendations.preferredEffectOrderPairs();
        check(pairs.equals(List.of(new OrderPreference(EffectCatalog.COMPRESSION_ARTIFACT, EffectCatalog.SCANLINES),
                new OrderPreference(EffectCatalog.CHROMA_SUBSAMPLING, EffectCatalog.RGB_SPLIT),
                new OrderPreference(EffectCatalog.COMPRESSION_ARTIFACT, EffectCatalog.BLOCK_CORRUPTION),
                new OrderPreference(EffectCatalog.SIGNAL_DROPOUT, EffectCatalog.DEAD_PIXEL))), "approved pairs");
        rejects(UnsupportedOperationException.class, pairs::clear);
        rejects(NullPointerException.class, () -> EffectStackRecommendations.recommendedSimultaneousEffectCount(null));
        rejects(NullPointerException.class, () -> new CountRecommendation(null, OptionalInt.empty()));
        rejects(NullPointerException.class, () -> new CountRecommendation(OptionalInt.empty(), null));
        rejects(IllegalArgumentException.class, () -> new CountRecommendation(OptionalInt.of(-1), OptionalInt.empty()));
        rejects(IllegalArgumentException.class, () -> new CountRecommendation(OptionalInt.empty(), OptionalInt.of(-1)));
        rejects(IllegalArgumentException.class, () -> new CountRecommendation(OptionalInt.of(3), OptionalInt.of(2)));
        rejects(NullPointerException.class, () -> new OrderPreference(null, EffectCatalog.NOISE));
        rejects(NullPointerException.class, () -> new OrderPreference(EffectCatalog.NOISE, null));
        rejects(IllegalArgumentException.class, () -> new OrderPreference(EffectCatalog.NOISE, EffectCatalog.NOISE));
        check(new CountRecommendation(OptionalInt.empty(), OptionalInt.of(2)).minimum().isEmpty(), "optional lower bound");
        check(new CountRecommendation(OptionalInt.of(0), OptionalInt.empty()).maximum().isEmpty(), "optional upper bound");
    }

    /** Verifies the expected exception type without swallowing unexpected failures.
     * @param type required exception class
     * @param action operation expected to reject input
     */
    private static void rejects(Class<? extends RuntimeException> type, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            check(type.isInstance(exception), "expected " + type.getSimpleName());
            return;
        }
        throw new AssertionError("expected " + type.getSimpleName());
    }

    /** Counts a successful assertion or stops with a diagnostic message.
     * @param condition required condition
     * @param message failure description
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
