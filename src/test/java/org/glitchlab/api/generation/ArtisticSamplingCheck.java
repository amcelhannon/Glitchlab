package org.glitchlab.api.generation;

import java.util.Random;
import java.util.OptionalDouble;
import org.glitchlab.thresholds.BooleanPreference;
import org.glitchlab.thresholds.DoubleRange;
import org.glitchlab.thresholds.NoiseThresholds;
import org.glitchlab.thresholds.ScanLineThresholds;

/** Checks the approved continuous and categorical sampling contracts independently of rendering. */
public final class ArtisticSamplingCheck {
    /** Prevents construction of this static verification utility.
     */
    private ArtisticSamplingCheck() { }

    /** Verifies preferred defaults, random distribution formulas, manual overrides and seed behavior. */
    public static void run() {
        verifyExtremeRanges();
        var noise = new NoiseThresholds();
        var scan = new ScanLineThresholds();
        check(noise.allowColorBlocks() == BooleanPreference.EQUAL && !noise.defaultAllowColorBlocks(), "noise policy");
        check(scan.randomizeDarkness() == BooleanPreference.EQUAL && scan.defaultRandomizeDarkness(), "darkness policy");
        check(scan.transitionLines() == BooleanPreference.EQUAL && scan.defaultTransitionLines(), "transition policy");
        var np = EffectCatalog.NOISE.createPreferredParameters();
        var sp = EffectCatalog.SCANLINES.createPreferredParameters();
        check(!np.allowColorBlocks() && np.maxBrightnessChange() == 25.0 / 255, "noise default");
        check(sp.randomizeDarkness() && sp.transitionLines() && sp.darkness() == 50.0 / 255, "scanline defaults");
        for (var policy : new SamplingPolicy[]{SamplingPolicy.UNIFORM, SamplingPolicy.PREFERRED}) {
            int noiseOffGrid = 0, scanOffGrid = 0, noiseEnabled = 0, darknessEnabled = 0, transitionsEnabled = 0;
            int n = 4096;
            for (int i = 0; i < n; i++) {
                long seed = 1_000_003L * i + 317L;
                // A single random field makes the first Java Random draw independently predictable.
                double q = new Random(seed).nextDouble();
                var options = new SamplingOptions(policy, 1.0);
                var nc = ParameterChoices.preferred().withRandom(EffectCatalog.MAX_BRIGHTNESS_CHANGE)
                        .withManual(EffectCatalog.ALLOW_COLOR_BLOCKS, true);
                var sc = ParameterChoices.preferred().withRandom(EffectCatalog.DARKNESS)
                        .withManual(EffectCatalog.TRANSITION_LINES, false);
                var nr = EffectCatalog.NOISE.createResolvedParameters(nc, seed, options);
                var sr = EffectCatalog.SCANLINES.createResolvedParameters(sc, seed, options);
                check(Math.abs(nr.maxBrightnessChange() - reference(noise.maxBrightnessChange(), q, policy)) < 1e-15,
                        "noise continuous reference");
                check(Math.abs(sr.darkness() - reference(scan.darkness(), q, policy)) < 1e-15, "scanline continuous reference");
                check(noise.maxBrightnessChange().contains(nr.maxBrightnessChange()) && nr.allowColorBlocks(), "noise range and manual override");
                check(scan.darkness().contains(sr.darkness()) && !sr.transitionLines(), "scanline range and manual override");
                if (Math.abs(nr.maxBrightnessChange() * 255 - Math.rint(nr.maxBrightnessChange() * 255)) > 1e-8) noiseOffGrid++;
                if (Math.abs(sr.darkness() * 255 - Math.rint(sr.darkness() * 255)) > 1e-8) scanOffGrid++;
                // A fair policy must ignore even an extreme preferred-category weighting.
                var sampler = new ParameterSampler(seed, options);
                var reference = new Random(seed);
                check(sampler.sampleBoolean(noise.allowColorBlocks(), noise.defaultAllowColorBlocks()) == reference.nextBoolean(), "fair draw");
                check(sampler.sampleBoolean(scan.randomizeDarkness(), scan.defaultRandomizeDarkness()) == reference.nextBoolean(), "fair draw with true default");
                check(sampler.sampleBoolean(scan.transitionLines(), scan.defaultTransitionLines()) == reference.nextBoolean(), "third fair draw");
                check(sampler.nextUniformFraction() == reference.nextDouble(), "draw order");
                var allNoise = EffectCatalog.NOISE.createResolvedParameters(ParameterChoices.random(), seed, options);
                var allScan = EffectCatalog.SCANLINES.createResolvedParameters(ParameterChoices.random(), seed, options);
                check(allNoise.equals(EffectCatalog.NOISE.createResolvedParameters(ParameterChoices.random(), seed, options)), "noise replay");
                check(allScan.equals(EffectCatalog.SCANLINES.createResolvedParameters(ParameterChoices.random(), seed, options)), "scan replay");
                if (allNoise.allowColorBlocks()) noiseEnabled++;
                if (allScan.randomizeDarkness()) darknessEnabled++;
                if (allScan.transitionLines()) transitionsEnabled++;
            }
            check(noiseOffGrid > 4000 && scanOffGrid > 4000, "continuous off-grid values");
            for (int count : new int[]{noiseEnabled, darknessEnabled, transitionsEnabled}) {
                check(Math.abs(count / (double) n - .5) < .04, "catalog fair selection frequency");
            }
            System.out.printf("%s: %d noise / %d scanline off-grid values of %d; true counts %d/%d/%d%n",
                    policy, noiseOffGrid, scanOffGrid, n, noiseEnabled, darknessEnabled, transitionsEnabled);
        }
        var exact = new ParameterSampler(123, new SamplingOptions(SamplingPolicy.EXACT_PREFERRED));
        check(!exact.sampleBoolean(BooleanPreference.EQUAL, false) && exact.sampleBoolean(BooleanPreference.EQUAL, true), "exact defaults");
        check(exact.nextUniformFraction() == new Random(123).nextDouble(), "exact consumes no random draw");
        for (var policy : BooleanPreference.values()) {
            if (policy == BooleanPreference.EQUAL) continue;
            try {
                new ParameterSampler(1, SamplingOptions.defaults()).sampleBoolean(policy, false);
                throw new AssertionError("unapproved policy accepted");
            } catch (IllegalArgumentException expected) { /* Correct. */ }
        }
        System.out.println("ArtisticSamplingCheck passed: 8192 reference cases per effect, threshold-owned defaults, fair draws, manual overrides and replay.");
    }

    /** Verifies finite samples for endpoint overflow, squared-width overflow and underflow. */
    private static void verifyExtremeRanges() {
        var symmetric = new DoubleRange(-Double.MAX_VALUE, OptionalDouble.empty(), Double.MAX_VALUE);
        check(new ParameterSampler(1, new SamplingOptions(SamplingPolicy.EXACT_PREFERRED))
                .sampleDouble(symmetric) == 0, "overflow-safe exact midpoint");
        for (var policy : new SamplingPolicy[]{SamplingPolicy.UNIFORM, SamplingPolicy.PREFERRED}) {
            for (double magnitude : new double[]{Double.MAX_VALUE, 1e200, 1e-200, Double.MIN_VALUE}) {
                var range = new DoubleRange(-magnitude, OptionalDouble.of(0), magnitude);
                for (int seed = 0; seed < 100; seed++) {
                    var sampler = new ParameterSampler(seed * 1000003L, new SamplingOptions(policy));
                    double sample = sampler.sampleDouble(range);
                    check(Double.isFinite(sample) && range.contains(sample), "extreme finite sample");
                    if (magnitude > Double.MIN_VALUE) {
                        double q = new Random(seed * 1000003L).nextDouble();
                        double expected = policy == SamplingPolicy.UNIFORM ? 2 * q - 1
                                : q < .5 ? -1 + Math.sqrt(2*q) : 1 - Math.sqrt(2*(1-q));
                        check(Math.abs(sample / magnitude - expected) < 2e-15, "extreme normalized quantile");
                    }
                }
            }
        }
    }

    /** Evaluates a uniform or triangular quantile with an independently written formula.
     * @param range artistic minimum, preferred and maximum values
     * @param q uniform quantile in [0, 1]
     * @param policy uniform or preferred sampling policy
     * @return reference sampled value
     */
    private static double reference(DoubleRange range, double q, SamplingPolicy policy) {
        double a = range.minimum(), b = range.maximum(), c = range.preferred().orElseThrow();
        if (policy == SamplingPolicy.UNIFORM) return a * (1 - q) + b * q;
        double split = (c - a) / (b - a);
        if (q < split) return a + Math.sqrt(q * (c - a) * (b - a));
        return b - Math.sqrt((1 - q) * (b - c) * (b - a));
    }

    /** Fails immediately when a reference contract is violated.
     * @param ok assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
