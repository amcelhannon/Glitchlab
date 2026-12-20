package org.glitchlab;

import org.glitchlab.api.stack.EffectStepFactory;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.EffectStep;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.SamplingPolicy;

/** Cross-effect contract checks independent of renderer internals. */
final class IndependentContractCheck {
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(4172, .5);
    /** Raster types used to verify ownership and conversion behavior. */
    private static final int[] TYPES = {
        BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_ARGB_PRE,
        BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_BYTE_GRAY,
        BufferedImage.TYPE_BYTE_INDEXED
    };

    /** Prevents construction of this static verification utility.
     */
    private IndependentContractCheck() { }

    /** Exercises every ordinary profile against heterogeneous raster layouts and custom effect boundary violations.
     */
    static void run() {
        int cases = 0;
        for (EffectParameterPolicy<?> profile : EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> !candidate.getDefinition().requiresPreparation()).toList()) {
            for (int type : TYPES) {
                for (int[] size : new int[][]{{1, 1}, {1, 37}, {37, 1}, {13, 9}}) {
                    BufferedImage parent = sample(size[0] + 4, size[1] + 4, type);
                    BufferedImage source = parent.getSubimage(2, 2, size[0], size[1]);
                    verifyProfile(profile, source, parent);
                    cases++;
                }
            }
        }
        verifyCustomEffectBoundary();
        System.out.println("Independent contracts: " + cases + " cross-effect raster/shape cases and custom output validation passed");
    }

    /** Checks one typed profile against a heterogeneous source raster and its parent storage.
     * @param profile typed parameter policy under test
     * @param source source fixture
     * @param parent parent image sharing source raster storage
     * @param <P> effect parameter type
     */
    private static <P> void verifyProfile(EffectParameterPolicy<P> profile, BufferedImage source, BufferedImage parent) {
        String label = profile.getName() + " / raster " + source.getType() + " / "
                + source.getWidth() + "x" + source.getHeight();
        int[] before = pixels(parent);
        P active = profile.sampleParameters(112, SamplingPolicy.EXACT_PREFERRED);
        BufferedImage result = EffectStepFactory.createEffectStepFromExplicitParameters(profile, active, 1, CONTEXT, EffectRegion.FULL_IMAGE).apply(source);
        BufferedImage second = EffectStepFactory.createEffectStepFromExplicitParameters(profile, active, 1, CONTEXT, EffectRegion.FULL_IMAGE).apply(source);
        check(result.getWidth() == source.getWidth() && result.getHeight() == source.getHeight(), label + " dimensions");
        check(result.getType() == BufferedImage.TYPE_INT_ARGB, label + " output type");
        check(result.getRaster().getDataBuffer() != source.getRaster().getDataBuffer(), label + " source alias");
        check(result.getRaster().getDataBuffer() != second.getRaster().getDataBuffer(), label + " output alias");
        check(Arrays.equals(pixels(result), pixels(second)), label + " exact replay");
        result.setRGB(0, 0, result.getRGB(0, 0) ^ 0xffffffff);
        check(Arrays.equals(before, pixels(parent)), label + " parent mutation");
        BufferedImage inactive = EffectStepFactory.createEffectStepFromExplicitParameters(profile, active, 0, CONTEXT, EffectRegion.FULL_IMAGE).apply(source);
        check(Arrays.equals(pixels(source), pixels(inactive)), label + " inactive identity");
    }

    /** Builds a deterministic image fixture with the requested raster dimensions.
     * @param width width in pixels
     * @param height height in pixels
     * @param type BufferedImage raster type
     * @return independent fixture image
     */
    private static BufferedImage sample(int width, int height, int type) {
        var image = new BufferedImage(width, height, type);
        var random = new Random(617);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, random.nextInt());
        }
        return image;
    }

    /** Checks that custom effects returning invalid or aliased images are rejected.
     */
    private static void verifyCustomEffectBoundary() {
        var source = sample(7, 5, BufferedImage.TYPE_INT_ARGB);
        rejectOutput(source, (image, p, c) -> null, "null");
        rejectOutput(source, (image, p, c) -> image, "same image");
        rejectOutput(source, (image, p, c) -> new BufferedImage(5, 7, BufferedImage.TYPE_INT_ARGB), "transposed dimensions");
        rejectOutput(source, (image, p, c) -> new BufferedImage(7, 5, BufferedImage.TYPE_INT_RGB), "wrong type");
        // The public contract expressly does not promise detection of all shared storage.
        FrameEffect<String> alias = (image, p, c) -> new BufferedImage(image.getColorModel(),
                image.getRaster().createWritableTranslatedChild(0, 0), false, null);
        // A future, stricter implementation may detect this alias; do not require it to accept the violation.
        try {
            BufferedImage result = EffectPipeline.apply(source, List.of(new EffectStep<>(alias, "test", CONTEXT)));
            if (result.getRaster().getDataBuffer() == source.getRaster().getDataBuffer()) {
                System.out.println("Custom effect alias example: caller contract is required");
            }
        } catch (IllegalStateException detectedAlias) {
            // Explicit rejection is also a valid response to a contract violation.
        }
    }

    /** Applies a deliberately invalid custom renderer and requires boundary rejection.
     * @param source source fixture
     * @param effect custom renderer under test
     * @param label diagnostic identifying the case
     */
    private static void rejectOutput(BufferedImage source, FrameEffect<String> effect, String label) {
        try {
            EffectPipeline.apply(source, List.of(new EffectStep<>(effect, "test", CONTEXT)));
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Pipeline accepted invalid custom output: " + label);
    }

    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
