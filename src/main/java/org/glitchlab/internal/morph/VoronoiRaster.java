package org.glitchlab.internal.morph;

import java.awt.image.BufferedImage;
import java.util.Objects;
import org.glitchlab.internal.ImageSupport;

/**
 * Rasterizes colored Voronoi sites using an exact CPU nearest-site search
 * (squared Euclidean distance in double precision; lowest site index wins ties).
 * Pixel-rearrangement inspiration: Spu7Nix's obamify
 * (https://github.com/Spu7Nix/obamify, MIT, copyright 2025 Spu7Nix).
 * This implementation expands spatial bucket perimeters, not jump-flooding passes.
 * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
 */
public final class VoronoiRaster {
    /** Pixel coordinates denote centers, halfway between consecutive pixel edges. */
    private static final double PIXEL_CENTER_OFFSET = 0.5;
    /** Sentinel for a query that has not yet found a candidate site. */
    private static final int NO_SITE = -1;

    /** Prevents instantiation of this static rasterization utility. */
    private VoronoiRaster() { }

    /**
     * Renders arbitrary output dimensions using the existing grid-space Euclidean metric.
     * The output pixel center (column + 0.5, row + 0.5) is expressed in grid units by
     * multiplying each coordinate by its grid extent and dividing by its output extent.
     * Independent axis ratios allow nonuniform output dimensions while the squared
     * Euclidean distance remains in grid space, not output-pixel space. Colors are
     * selected exactly, never interpolated. Equal squared distances prefer the lowest site index.
     * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
     * @param width positive grid width in cells
     * @param height positive grid height in cells
     * @param renderWidth positive output width in pixels
     * @param renderHeight positive output height in pixels
     * @param colors packed ARGB colors in source-site order, borrowed read-only
     * @param xCoordinates horizontal positions in grid units, borrowed read-only
     * @param yCoordinates vertical positions in grid units, borrowed read-only
     * @return independent TYPE_INT_ARGB output of the requested dimensions
     * @throws IllegalArgumentException if dimensions, site arrays, positions or output budget are invalid
     * @throws NullPointerException if an array is null
     */
    public static BufferedImage renderToDimensions(int width, int height, int renderWidth,
            int renderHeight, int[] colors, float[] xCoordinates, float[] yCoordinates) {
        Objects.requireNonNull(colors, "colors");
        Objects.requireNonNull(xCoordinates, "xCoordinates");
        Objects.requireNonNull(yCoordinates, "yCoordinates");
        MorphLimits.validateAndCountOutputPixels(width, height);
        MorphLimits.validateAndCountOutputPixels(renderWidth, renderHeight);
        int siteCount = Math.multiplyExact(width, height);
        if (colors.length != siteCount || xCoordinates.length != siteCount
                || yCoordinates.length != siteCount) {
            throw new IllegalArgumentException("Site arrays must match the grid area");
        }
        validateSiteCoordinates(width, height, xCoordinates, yCoordinates);

        SpatialBucketGrid buckets = new SpatialBucketGrid(width, height, siteCount);
        buckets.rebuild(xCoordinates, yCoordinates);
        NearestSiteSearch search = new NearestSiteSearch(buckets, xCoordinates, yCoordinates);
        // Write directly to a fresh, owned raster rather than copying a second full-size array.
        BufferedImage output = new BufferedImage(renderWidth, renderHeight, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        for (int row = 0; row < renderHeight; row++) {
            // The half-integer center times the bounded grid extent is exactly
            // representable in double precision. Divide last to avoid rounding the
            // scale factor before multiplication and perturbing exact boundary ties.
            double queryY = (row + PIXEL_CENTER_OFFSET) * height / renderHeight;
            int rowStart = row * renderWidth;
            for (int column = 0; column < renderWidth; column++) {
                double queryX = (column + PIXEL_CENTER_OFFSET) * width / renderWidth;
                pixels[rowStart + column] = colors[search.findNearestSiteIndex(queryX, queryY)];
            }
        }
        return output;
    }

    /**
     * Rejects nonfinite or out-of-grid positions before indexing spatial buckets.
     * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
     * @param width positive grid width in cells
     * @param height positive grid height in cells
     * @param xCoordinates horizontal coordinates, one per site
     * @param yCoordinates vertical coordinates, same length as xCoordinates
     * @throws IllegalArgumentException if a site is outside the half-open grid bounds or nonfinite
     */
    private static void validateSiteCoordinates(int width, int height, float[] xCoordinates,
                                                float[] yCoordinates) {
        for (int site = 0; site < xCoordinates.length; site++) {
            // Widen to double so large integer grid bounds are not rounded to float.
            double x = xCoordinates[site];
            double y = yCoordinates[site];
            if (!Double.isFinite(x) || !Double.isFinite(y)
                    || x < 0 || x >= width || y < 0 || y >= height) {
                throw new IllegalArgumentException("Site outside frame: " + site);
            }
        }
    }

    /** Per-render nearest-site workspace; reused for pixels but never shared across renders. */
    private static final class NearestSiteSearch {
        /** Read-only bucket index for this render. */
        private final SpatialBucketGrid buckets;
        /** Source-indexed horizontal site positions. */
        private final float[] xCoordinates;
        /** Source-indexed vertical site positions. */
        private final float[] yCoordinates;
        /** Horizontal pixel-center query coordinate in grid units. */
        private double queryX;
        /** Vertical pixel-center query coordinate in grid units. */
        private double queryY;
        /** Smallest squared grid-space distance observed during the current query. */
        private double bestSquaredDistance;
        /** Source index of the best candidate for the current query. */
        private int bestSiteIndex;

        /**
         * Borrows the indexed positions for repeated nearest-site queries within one render.
         * @param buckets populated grid corresponding to the positions
         * @param xCoordinates horizontal positions in grid-cell units
         * @param yCoordinates vertical positions in grid-cell units
         */
        private NearestSiteSearch(SpatialBucketGrid buckets, float[] xCoordinates, float[] yCoordinates) {
            this.buckets = buckets;
            this.xCoordinates = xCoordinates;
            this.yCoordinates = yCoordinates;
        }

        /**
         * Searches successive Chebyshev-distance bucket perimeters until all unseen
         * sites are strictly farther than the best candidate.
         * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
         * @param queryX horizontal pixel-center position in grid-cell units
         * @param queryY vertical pixel-center position in grid-cell units
         * @return nearest site index, preferring the lowest index on equal squared distance
         */
        private int findNearestSiteIndex(double queryX, double queryY) {
            this.queryX = queryX;
            this.queryY = queryY;
            bestSquaredDistance = Double.POSITIVE_INFINITY;
            bestSiteIndex = NO_SITE;
            int centerColumn = buckets.calculateBucketColumn(queryX);
            int centerRow = buckets.calculateBucketRow(queryY);
            for (int bucketRadius = 0; ; bucketRadius++) {
                int left = Math.max(0, centerColumn - bucketRadius);
                int right = Math.min(buckets.width - 1, centerColumn + bucketRadius);
                int top = Math.max(0, centerRow - bucketRadius);
                int bottom = Math.min(buckets.height - 1, centerRow + bucketRadius);
                visitBucketPerimeter(centerColumn, centerRow, bucketRadius, left, right);

                // The closest unvisited boundary supplies a distance lower bound.
                // A strict comparison is required: a tied site could have a lower index.
                double lowerBound = calculateUnvisitedDistanceLowerBound(left, right, top, bottom);
                if (bestSiteIndex != NO_SITE && lowerBound * lowerBound > bestSquaredDistance) {
                    return bestSiteIndex;
                }
            }
        }

        /**
         * Calculates the shortest axis distance to any unvisited bucket region.
         * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
         * @param left inclusive searched column minimum
         * @param right inclusive searched column maximum
         * @param top inclusive searched row minimum
         * @param bottom inclusive searched row maximum
         * @return nonnegative distance in grid-cell units, or positive infinity if fully searched
         */
        private double calculateUnvisitedDistanceLowerBound(int left, int right, int top, int bottom) {
            double lowerBound = Double.POSITIVE_INFINITY;
            if (left > 0) lowerBound = Math.min(lowerBound, queryX - left);
            if (right < buckets.width - 1) lowerBound = Math.min(lowerBound, right + 1 - queryX);
            if (top > 0) lowerBound = Math.min(lowerBound, queryY - top);
            if (bottom < buckets.height - 1) lowerBound = Math.min(lowerBound, bottom + 1 - queryY);
            return lowerBound;
        }

        /**
         * Visits only newly reached buckets at the given Chebyshev distance.
         * Horizontal edges include corners; vertical edges exclude them.
         * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
         * @param column center bucket column
         * @param row center bucket row
         * @param bucketRadius nonnegative Chebyshev distance in buckets
         * @param left clipped left column of the searched rectangle
         * @param right clipped right column of the searched rectangle
         */
        private void visitBucketPerimeter(int column, int row, int bucketRadius, int left, int right) {
            if (bucketRadius == 0) {
                visitBucket(column, row);
                return;
            }
            int topEdge = row - bucketRadius;
            int bottomEdge = row + bucketRadius;
            if (topEdge >= 0) {
                for (int x = left; x <= right; x++) visitBucket(x, topEdge);
            }
            if (bottomEdge < buckets.height) {
                for (int x = left; x <= right; x++) visitBucket(x, bottomEdge);
            }
            int leftEdge = column - bucketRadius;
            int rightEdge = column + bucketRadius;
            int firstSideRow = Math.max(0, topEdge + 1);
            int lastSideRow = Math.min(buckets.height - 1, bottomEdge - 1);
            // Skip an entire side when it lies outside the grid, especially on narrow grids.
            if (leftEdge >= 0) {
                for (int y = firstSideRow; y <= lastSideRow; y++) visitBucket(leftEdge, y);
            }
            if (rightEdge < buckets.width) {
                for (int y = firstSideRow; y <= lastSideRow; y++) visitBucket(rightEdge, y);
            }
        }

        /**
         * Compares all sites in one bucket against the current best using squared distance.
         * See the developer guide, "Voronoi morph — exact nearest-site rasterization".
         * @param column valid bucket column
         * @param row valid bucket row
         */
        private void visitBucket(int column, int row) {
            for (int site = buckets.firstSiteIndex(column, row); site >= 0; site = buckets.nextSiteIndex(site)) {
                double dx = queryX - xCoordinates[site];
                double dy = queryY - yCoordinates[site];
                double squaredDistance = dx * dx + dy * dy;
                if (squaredDistance < bestSquaredDistance
                        || (squaredDistance == bestSquaredDistance && site < bestSiteIndex)) {
                    bestSquaredDistance = squaredDistance;
                    bestSiteIndex = site;
                }
            }
        }
    }
}
