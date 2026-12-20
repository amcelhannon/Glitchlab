package org.glitchlab.internal.morph;

import java.util.Arrays;

/**
 * Indexes moving sites by the unit grid square containing each site. A bucket
 * is the collection of site indices belonging to one such square; it may be
 * empty or contain several sites. It is a search index, not a Voronoi cell.
 * Two reusable integer arrays form the chains of indices without allocating
 * a list or node for every site.
 * This mutable workspace is local to one simulation or raster operation.
 * See the developer guide, "Voronoi morph — spatial buckets and motion".
 */
final class SpatialBucketGrid {
    /** Sentinel marking an empty bucket or the end of a site chain. */
    private static final int NO_SITE = -1;
    /** Number of unit buckets horizontally. */
    final int width;
    /** Number of unit buckets vertically. */
    final int height;
    // One entry per grid square: first site index, or NO_SITE for an empty bucket.
    /** Head site index for each bucket, or the empty sentinel. */
    private final int[] firstSiteByBucket;
    // One entry per site: the next site in the same square, or NO_SITE at the end.
    /** Next site in the same bucket, or the end sentinel. */
    private final int[] nextSiteInBucket;

    /**
     * Allocates one bucket per unit grid square and one link per site.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param width grid width in cells, positive
     * @param height grid height in cells, positive
     * @param siteCount number of sites, nonnegative
     * @throws IllegalArgumentException if dimensions or count are invalid
     * @throws ArithmeticException if the grid area exceeds the int range
     */
    SpatialBucketGrid(int width, int height, int siteCount) {
        if (width < 1 || height < 1 || siteCount < 0) {
            throw new IllegalArgumentException("Invalid spatial bucket dimensions or site count");
        }
        this.width = width;
        this.height = height;
        firstSiteByBucket = new int[Math.multiplyExact(width, height)];
        nextSiteInBucket = new int[siteCount];
        Arrays.fill(firstSiteByBucket, NO_SITE);
    }

    /**
     * Replaces all bucket memberships using the current site positions.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param xCoordinates horizontal site coordinates in grid-cell units
     * @param yCoordinates vertical site coordinates in grid-cell units
     * Both arrays must contain one finite, in-grid coordinate per site;
     * callers establish the coordinate bounds before indexing.
     * @throws IllegalArgumentException if either array has the wrong length
     */
    void rebuild(float[] xCoordinates, float[] yCoordinates) {
        if (xCoordinates.length != nextSiteInBucket.length
                || yCoordinates.length != nextSiteInBucket.length) {
            throw new IllegalArgumentException("Coordinate counts must match the site count");
        }
        Arrays.fill(firstSiteByBucket, NO_SITE);
        // Prepending in reverse order makes each chain ascend by site index.
        for (int site = xCoordinates.length - 1; site >= 0; site--) {
            int bucket = calculateBucketRow(yCoordinates[site]) * width + calculateBucketColumn(xCoordinates[site]);
            nextSiteInBucket[site] = firstSiteByBucket[bucket];
            firstSiteByBucket[bucket] = site;
        }
    }

    /**
     * Converts a finite horizontal coordinate to its containing column,
     * clamped to the grid for boundary queries.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param x horizontal coordinate in grid-cell units
     * @return zero-based bucket column
     */
    int calculateBucketColumn(double x) {
        return Math.clamp((int) x, 0, width - 1);
    }

    /**
     * Converts a finite vertical coordinate to its containing row,
     * clamped to the grid for boundary queries.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param y vertical coordinate in grid-cell units
     * @return zero-based bucket row
     */
    int calculateBucketRow(double y) {
        return Math.clamp((int) y, 0, height - 1);
    }

    /**
     * Starts traversal of a bucket without exposing its mutable storage.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param column valid zero-based bucket column
     * @param row valid zero-based bucket row
     * @return first site index, or -1 for an empty bucket
     */
    int firstSiteIndex(int column, int row) {
        return firstSiteByBucket[row * width + column];
    }

    /**
     * Continues traversal after a site from the current index.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param siteIndex valid site index from the current bucket chain
     * @return next site index, or -1 at the end of the chain
     */
    int nextSiteIndex(int siteIndex) {
        return nextSiteInBucket[siteIndex];
    }
}
