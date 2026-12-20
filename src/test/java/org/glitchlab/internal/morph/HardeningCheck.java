package org.glitchlab.internal.morph;

import org.glitchlab.api.morph.VoronoiMorph;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import java.awt.image.BufferedImage;

/** Regressions for extreme geometry and early work guards. */
public final class HardeningCheck {
    /** Prevents construction of this static verification utility.
     */
    private HardeningCheck() { }

    /** Checks morph resource limits and extreme aspect-ratio fitting without oversized intermediates.
     */
    public static void run() {
        // 2.4 billion virtual pixels on one axis, but only 24,000 output cells.
        checkExtremeCrop(false);
        checkExtremeCrop(true);
        var image = new BufferedImage(120, 100, BufferedImage.TYPE_INT_ARGB);
        var target = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        rejects(() -> VoronoiMorph.prepareMorphPlan(image, target, parameters(12_000, Integer.MAX_VALUE), 1), "Refinement");
        rejects(() -> MorphLimits.validateAndCountOutputPixels(Integer.MAX_VALUE, 2), "Output");
        rejects(() -> VoronoiMorph.prepareMorphPlan(image, target, parameters(12_000, 1), 1, 11_999), "Refinement");
        var big = new BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB);
        rejects(() -> VoronoiMorph.prepareMorphPlan(big, target, parameters(160_000, 0), 1), "Trajectory");
        var small = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        VoronoiMorph.prepareMorphPlan(small, small, parameters(4, 1), 1, 4);
        var dimensions = PreparedImagesForMorphing.calculateGridDimensions(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        if ((long) dimensions.width() * dimensions.height() > Integer.MAX_VALUE) throw new AssertionError("Cell budget overflow");
        System.out.println("Morph hardening: extreme crop, patterned center, fitting modes, allocation and refinement guards passed");
    }

    /** Tests center-crop fitting for a narrow source in either orientation.
     * @param transpose whether to exchange width and height
     */
    private static void checkExtremeCrop(boolean transpose) {
        var source = new BufferedImage(transpose ? 12_000 : 2, transpose ? 2 : 12_000, BufferedImage.TYPE_INT_ARGB);
        var target = new BufferedImage(transpose ? 1 : 200_000, transpose ? 200_000 : 1, BufferedImage.TYPE_INT_ARGB);
        // The center stripe is much wider than the bicubic support. Center crop must yield its exact color.
        for (int i = 0; i < 200_000; i++) {
            int color = i >= 99_990 && i < 100_010 ? 0xff49a873 : 0xffbe5233;
            target.setRGB(transpose ? 0 : i, transpose ? i : 0, color);
        }
        var cropped = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, 24_000, VoronoiMorphParameters.Fit.CENTER_CROP).target();
        for (int y = 0; y < cropped.getHeight(); y++) for (int x = 0; x < cropped.getWidth(); x++) {
            if (cropped.getRGB(x,y) != 0xff49a873) throw new AssertionError("Extreme center crop mismatch: " + x + "," + y);
        }
        var padded = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, 24_000, VoronoiMorphParameters.Fit.PAD).target();
        if (padded.getRGB(0, 0) != 0) throw new AssertionError("Padding must be transparent");
        var stretched = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, 24_000, VoronoiMorphParameters.Fit.STRETCH).target();
        if ((stretched.getRGB(0, 0) >>> 24) != 255) throw new AssertionError("Stretch must remain opaque");
    }

    /** Creates morph settings with the requested cell and refinement limits.
     * @param budget maximum number of cells
     * @param swaps refinement proposal count
     * @return resolved morph parameters
     */
    private static VoronoiMorphParameters parameters(int budget, int swaps) {
        return new VoronoiMorphParameters(budget, VoronoiMorphParameters.Fit.CENTER_CROP,
                VoronoiMorphParameters.Strategy.HYBRID, .025, swaps, 1, 1.5, .6);
    }

    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param work operation expected to fail
     * @param field expected diagnostic fragment
     */
    private static void rejects(Runnable work, String field) {
        try { work.run(); }
        catch (IllegalArgumentException e) {
            if (e.getMessage().contains(field)) return;
            throw new AssertionError("Unexpected rejection", e);
        }
        throw new AssertionError("Missing rejection: " + field);
    }
}
