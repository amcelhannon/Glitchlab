package org.glitchlab.app;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Bounded contact sheet: thumbnails never replace the separately exported lossless originals. */
final class ComparisonGrid {
    /** Width of each thumbnail in pixels. */
    private static final int TILE_WIDTH = 320;
    /** Height of each thumbnail in pixels. */
    private static final int TILE_HEIGHT = 240;
    /** Caption strip height in pixels. */
    private static final int HEADER = 30;
    /** Maximum representative panels for a normal animation contact sheet. */
    static final int MAX_FRAME_PANELS = 12;
    /** Checkerboard square size in pixels. */
    private static final int CHECKER_SIZE = 16;
    /** Panel count above which four columns are used. */
    private static final int FOUR_COLUMN_THRESHOLD = 14;
    /** Panel count above which five columns are used. */
    private static final int FIVE_COLUMN_THRESHOLD = 20;
    /** Caption font size. */
    private static final int LABEL_FONT_SIZE = 14;
    /** Caption inset from the tile's left edge. */
    private static final int LABEL_LEFT = 8;
    /** Caption baseline measured from the top of the strip. */
    private static final int LABEL_BASELINE = 20;
    /** Owned thumbnail panels in insertion order. */
    private final List<Tile> tiles = new ArrayList<>();

    /** Creates an initially empty contact sheet. */
    ComparisonGrid() { }
    /** A label and its owned thumbnail, not a full-resolution frame.
     * @param label displayed panel caption
     * @param image independently owned thumbnail
     */
    private record Tile(String label, BufferedImage image) { }

    /** Chooses evenly spaced representative indices including both endpoints.
     * @param frame zero-based output index
     * @param count total number of output frames
     * @return whether this frame belongs in the contact sheet
     */
    static boolean shouldIncludeFrame(int frame, int count) {
        if (count <= MAX_FRAME_PANELS) return true;
        for (int panel = 0; panel < MAX_FRAME_PANELS; panel++) {
            if (frame == Math.round((double) panel * (count - 1) / (MAX_FRAME_PANELS - 1))) return true;
        }
        return false;
    }

    /** Creates an aspect-preserving thumbnail with a transparency checkerboard.
     * The input image is used only during this call and is never retained.
     * @param label caption to place above the thumbnail
     * @param image full-resolution image to sample
     */
    void add(String label, BufferedImage image) {
        validatePanelCount(tiles.size() + 1L);
        var thumbnail = new BufferedImage(TILE_WIDTH, TILE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = thumbnail.createGraphics();
        try {
            graphics.setColor(new Color(225, 225, 225));
            graphics.fillRect(0, 0, TILE_WIDTH, TILE_HEIGHT);
            graphics.setColor(new Color(195, 195, 195));
            for (int y = 0; y < TILE_HEIGHT; y += CHECKER_SIZE) {
                for (int x = 0; x < TILE_WIDTH; x += CHECKER_SIZE) {
                    if ((x / CHECKER_SIZE + y / CHECKER_SIZE) % 2 == 0) {
                        graphics.fillRect(x, y, CHECKER_SIZE, CHECKER_SIZE);
                    }
                }
            }
            // Fit both dimensions without stretching the image or clipping its edges.
            double scale = Math.min((double) TILE_WIDTH / image.getWidth(),
                    (double) TILE_HEIGHT / image.getHeight());
            int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, (TILE_WIDTH - width) / 2, (TILE_HEIGHT - height) / 2, width, height, null);
        } finally {
            graphics.dispose();
        }
        tiles.add(new Tile(label, thumbnail));
    }

    /** Calculates the number of columns for the current panel count.
     * @param panels positive number of panels
     * @return column count for the contact sheet
     */
    private static int calculateColumnCount(long panels) {
        return panels > FIVE_COLUMN_THRESHOLD ? 5 : panels > FOUR_COLUMN_THRESHOLD ? 4 : (int) Math.min(3, panels);
    }

    /** Bounds the fixed-size thumbnail and contact-sheet pixel allocations before rendering.
     * @param panels number of panels including the original where applicable
     */
    static void validatePanelCount(long panels) {
        if (panels < 1 || panels > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid comparison panel count");
        int columns = calculateColumnCount(panels);
        long rows = (panels + columns - 1) / columns;
        long sheetPixels = columns * (long) TILE_WIDTH * rows * (TILE_HEIGHT + HEADER);
        long thumbnailPixels = panels * TILE_WIDTH * (long) TILE_HEIGHT;
        if (sheetPixels > Integer.MAX_VALUE - 8L || sheetPixels + thumbnailPixels > ExportLimits.comparisonPixelLimit()) {
            throw new IllegalArgumentException("Comparison contact-sheet pixel limit exceeded");
        }
    }

    /** Writes the labeled thumbnails in row-major order to a lossless PNG.
     * @param path destination PNG file
     * @throws IOException if writing fails
     */
    void write(Path path) throws IOException {
        if (tiles.isEmpty()) throw new IllegalStateException("No comparison panels");
        validatePanelCount(tiles.size());
        int columns = calculateColumnCount(tiles.size());
        int rows = (tiles.size() + columns - 1) / columns;
        var sheet = new BufferedImage(columns * TILE_WIDTH, rows * (TILE_HEIGHT + HEADER), BufferedImage.TYPE_INT_RGB);
        var graphics = sheet.createGraphics();
        try {
            graphics.setColor(new Color(27, 32, 40));
            graphics.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            graphics.setColor(Color.WHITE);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, LABEL_FONT_SIZE));
            for (int index = 0; index < tiles.size(); index++) {
                int x = index % columns * TILE_WIDTH;
                int y = index / columns * (TILE_HEIGHT + HEADER);
                Tile tile = tiles.get(index);
                graphics.drawString(tile.label(), x + LABEL_LEFT, y + LABEL_BASELINE);
                graphics.drawImage(tile.image(), x, y + HEADER, null);
            }
        } finally {
            graphics.dispose();
        }
        RecipeExporter.writeImage(sheet, path);
    }
}
