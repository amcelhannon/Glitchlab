package org.glitchlab.internal.morph;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.geom.AffineTransform;
import java.util.Objects;
import org.glitchlab.api.morph.VoronoiMorphParameters.Fit;
import org.glitchlab.internal.ImageSupport;

/**
 * Holds two images prepared on the same rectangular cell grid. The preparation
 * factory returns independent ARGB images; the record exposes those mutable
 * images to internal callers and is not an immutable public morph plan.
 * See the developer guide, "Voronoi morph — image preparation and allocation limits".
 * @param source prepared source supplying exact cell colors
 * @param target prepared target supplying matching colors
 */
public record PreparedImagesForMorphing(BufferedImage source, BufferedImage target) {
    // Bicubic interpolation uses a four-sample neighborhood per axis. Retain
    // two additional source pixels on each side of the visible crop.
    private static final int BICUBIC_FILTER_HALO = 2;

    /**
     * Prepares independently allocated images of matching dimensions. Retains
     * native source size unless its cell count exceeds the budget. Target padding
     * is transparent; resizing uses Java2D bicubic filtering.
     * See the developer guide, "Voronoi morph — image preparation and allocation limits".
     * @param source source image supplying cell colors
     * @param target target image supplying desired colors at each destination
     * @param budget positive maximum number of cells
     * @param fit target fitting policy
     * @return two independent standard ARGB images on the same grid
     * @throws NullPointerException if either image or fit is null
     * @throws IllegalArgumentException if budget is not positive
     */
    public static PreparedImagesForMorphing fitImagesToCellGrid(BufferedImage source, BufferedImage target, int budget, Fit fit) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(fit, "fit");
        Dimensions dimensions = calculateGridDimensions(source.getWidth(), source.getHeight(), budget);
        return new PreparedImagesForMorphing(fitImageToGrid(source, dimensions.width(), dimensions.height(), Fit.STRETCH),
                fitImageToGrid(target, dimensions.width(), dimensions.height(), fit));
    }

    /**
     * Calculates a grid that fits the cell budget without enlarging the source.
     * Scaling both dimensions by the square root of the area ratio preserves
     * aspect ratio before integer rounding. Each axis retains at least one cell.
     * See the developer guide, "Voronoi morph — image preparation and allocation limits".
     * @param sourceWidth source width in pixels
     * @param sourceHeight source height in pixels
     * @param budget maximum cell count
     * @return positive grid dimensions, with area no greater than budget
     * @throws IllegalArgumentException if any input is nonpositive
     */
    public static Dimensions calculateGridDimensions(int sourceWidth, int sourceHeight, int budget) {
        if (sourceWidth < 1 || sourceHeight < 1 || budget < 1) {
            throw new IllegalArgumentException("Positive source dimensions and cell budget required");
        }
        long sourceArea = (long) sourceWidth * sourceHeight;
        double scale = Math.min(1, Math.sqrt((double) budget / sourceArea));
        int width = Math.max(1, (int) Math.floor(sourceWidth * scale));
        int height = Math.max(1, (int) Math.floor(sourceHeight * scale));

        // Clamping a very thin axis to one cell can push the area over budget.
        // Shorten the longer axis to the largest integer length that fits.
        if ((long) width * height > budget) {
            if (width > height) {
                width = budget / height;
            } else {
                height = budget / width;
            }
        }
        return new Dimensions(width, height);
    }

    /** Calculated grid dimensions in cells.
     * @param width horizontal cell count
     * @param height vertical cell count
     */
    public record Dimensions(int width, int height) {}

    /**
     * Copies or resamples one image into a new grid-sized ARGB image.
     * Native-size copies preserve hidden RGB values through ImageSupport.copy.
     * See the developer guide, "Voronoi morph — image preparation and allocation limits".
     * @param image input image, not modified
     * @param width desired grid width
     * @param height desired grid height
     * @param fit fitting policy
     * @return independently allocated output image
     * @throws IllegalArgumentException if dimensions exceed the morph allocation limit
     * @throws NullPointerException if image or fit is null
     */
    public static BufferedImage fitImageToGrid(BufferedImage image, int width, int height, Fit fit) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(fit, "fit");
        MorphLimits.validateAndCountOutputPixels(width, height);
        int sourceWidth = image.getWidth();
        int sourceHeight = image.getHeight();
        if (sourceWidth == width && sourceHeight == height) {
            return ImageSupport.createARGBCopy(image);
        }

        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = output.createGraphics();
        try {
            graphics.setComposite(AlphaComposite.Src);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            if (fit == Fit.STRETCH) {
                graphics.drawImage(image, 0, 0, width, height, null);
            } else {
                drawAspectRatioFit(graphics, image, width, height, fit);
            }
        } finally {
            graphics.dispose();
        }
        return output;
    }

    /**
     * Draws a centered aspect-ratio-preserving crop or padded image. Rounded
     * destination dimensions use long arithmetic because the virtual crop
     * may exceed Java2D's integer destination rectangle even for a small grid.
     * See the developer guide, "Voronoi morph — image preparation and allocation limits".
     * @param graphics configured output drawing context
     * @param image input image
     * @param width output width
     * @param height output height
     * @param fit CENTER_CROP or PAD
     */
    private static void drawAspectRatioFit(Graphics2D graphics, BufferedImage image,
                                           int width, int height, Fit fit) {
        int sourceWidth = image.getWidth();
        int sourceHeight = image.getHeight();
        double horizontalScale = (double) width / sourceWidth;
        double verticalScale = (double) height / sourceHeight;
        double scale = fit == Fit.CENTER_CROP
                ? Math.max(horizontalScale, verticalScale)
                : Math.min(horizontalScale, verticalScale);
        long scaledWidth = Math.max(1, Math.round(sourceWidth * scale));
        long scaledHeight = Math.max(1, Math.round(sourceHeight * scale));

        if (scaledWidth <= Integer.MAX_VALUE && scaledHeight <= Integer.MAX_VALUE) {
            graphics.drawImage(image, (width - (int) scaledWidth) / 2,
                    (height - (int) scaledHeight) / 2, (int) scaledWidth, (int) scaledHeight, null);
        } else {
            drawVisibleSourceCrop(graphics, image, width, height, scaledWidth, scaledHeight);
        }
    }

    /**
     * Draws only the source rectangle visible through an oversized virtual crop.
     * Inverse scaling maps output edges to source coordinates; a filter halo
     * preserves nearby samples needed for bicubic interpolation. The translated
     * affine transform places the cropped source at its original output position.
     * See the developer guide, "Voronoi morph — image preparation and allocation limits".
     * @param graphics configured output drawing context
     * @param image input image
     * @param width actual output width
     * @param height actual output height
     * @param scaledWidth virtual destination width
     * @param scaledHeight virtual destination height
     */
    private static void drawVisibleSourceCrop(Graphics2D graphics, BufferedImage image,
                                              int width, int height, long scaledWidth, long scaledHeight) {
        int sourceWidth = image.getWidth();
        int sourceHeight = image.getHeight();
        double horizontalScale = (double) scaledWidth / sourceWidth;
        double verticalScale = (double) scaledHeight / sourceHeight;
        long left = (width - scaledWidth) / 2;
        long top = (height - scaledHeight) / 2;

        // Map the output viewport back to source coordinates and expand its bounds.
        int sourceLeft = (int) Math.max(0, Math.floor(-left / horizontalScale) - BICUBIC_FILTER_HALO);
        int sourceTop = (int) Math.max(0, Math.floor(-top / verticalScale) - BICUBIC_FILTER_HALO);
        int sourceRight = (int) Math.min(sourceWidth,
                Math.ceil((width - left) / horizontalScale) + BICUBIC_FILTER_HALO);
        int sourceBottom = (int) Math.min(sourceHeight,
                Math.ceil((height - top) / verticalScale) + BICUBIC_FILTER_HALO);
        var transform = new AffineTransform(horizontalScale, 0, 0, verticalScale,
                left + sourceLeft * horizontalScale, top + sourceTop * verticalScale);
        graphics.drawImage(image.getSubimage(sourceLeft, sourceTop,
                sourceRight - sourceLeft, sourceBottom - sourceTop), transform, null);
    }
}
