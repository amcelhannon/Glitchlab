package org.glitchlab.api.generation;

import java.util.Objects;
import java.util.Random;

import org.glitchlab.api.EffectRegion;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.thresholds.ScanLineThresholds;

/**
 * Explicit, seeded selection of rectangular effect regions. Ordinary effect
 * steps still default to the full image; parameter sampling does not select a
 * region. Manual regions can be constructed directly with {@link EffectRegion}.
 */
public final class RegionSampling {
    /**
     * Prevents creation of instances of this stateless utility.
     * See the developer guide, "Generation and temporal mathematics — RegionSampling".
     */
    private RegionSampling() { }

    /**
     * Samples width and height uniformly from their respective minimum to the
     * full image extent, then samples each position uniformly within the space
     * left by that dimension. This is not a uniform distribution over areas.
     * Scanlines enforce their approved minimum random height; other effects have
     * no additional artistic minimum. A minimum width of 1 selects a full-width
     * band, reproducing the full-width scanline region distribution.
     * A separate seed keeps these draws independent of parameter selection.
     *
     * See the developer guide, "Generation and temporal mathematics — RegionSampling".
     * @param effect built-in effect whose region constraints apply
     * @param seed region-selection seed, not the parameter or renderer seed
     * @param minimumWidth minimum fraction of image width [0, 1]
     * @param minimumHeight minimum fraction of image height [0, 1]
     * @return a normalized rectangle; actual extent is subject to floating-point
     *         rounding, and a small region may contain no pixel centers
     * @throws NullPointerException if effect is null
     * @throws IllegalArgumentException if a minimum is nonfinite or outside [0, 1]
     */
    public static EffectRegion sampleRegion(EffectDefinition<?> effect, long seed,
                                      double minimumWidth, double minimumHeight) {
        Objects.requireNonNull(effect, "effect");
        ParameterValidation.validateNormalizedValue(minimumWidth, "minimumWidth");
        ParameterValidation.validateNormalizedValue(minimumHeight, "minimumHeight");
        if (effect == EffectCatalog.SCANLINES) {
            minimumHeight = Math.max(minimumHeight, new ScanLineThresholds().minimumRegionHeight());
        }

        Random random = new Random(seed);
        double width = sampleExtent(random, minimumWidth);
        double left = sampleStart(random, width);
        double height = sampleExtent(random, minimumHeight);
        double top = sampleStart(random, height);
        return new EffectRegion(left, top, left + width, top + height);
    }

    /**
     * Maps a uniform draw to the allowed normalized extent. A fixed full extent
     * consumes no draw, including when the caller requests a full-width band.
     * See the developer guide, "Generation and temporal mathematics — RegionSampling".
     * @param random sequential region-selection stream
     * @param minimum smallest permitted extent [0, 1]
     * @return selected extent, up to floating-point rounding
     */
    private static double sampleExtent(Random random, double minimum) {
        if (minimum == 1) {
            return 1;
        }
        return InterpolationMath.interpolateLinearly(minimum, 1, random.nextDouble());
    }

    /**
     * Selects a starting edge so the entire sampled extent fits in the image.
     * See the developer guide, "Generation and temporal mathematics — RegionSampling".
     * @param random sequential region-selection stream
     * @param extent selected width or height [0, 1]
     * @return normalized starting edge in [0, 1 - extent]
     */
    private static double sampleStart(Random random, double extent) {
        if (extent == 1) {
            return 0;
        }
        return (1 - extent) * random.nextDouble();
    }
}
