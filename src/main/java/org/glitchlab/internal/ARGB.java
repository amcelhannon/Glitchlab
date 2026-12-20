package org.glitchlab.internal;

/**
 * Shared constants and operations for Java's packed ARGB pixels (alpha, red, green and blue).
 * Each channel occupies eight bits of a 32-bit integer. Alpha occupies the
 * highest eight bits; blue occupies the lowest eight bits.
 * See Java's {@link java.awt.image.ColorModel#getRGBdefault()} for the format.
 * A packed pixel is a signed Java int, but each individual channel is unsigned.
 * Use CHANNEL_MASK to select bits and MAX_CHANNEL_VALUE for arithmetic bounds.
 * Both constants have the same value because all eight bits set represent 255.
 * These operations only rearrange bits: they do not convert color spaces or alter
 * opacity. A fully transparent pixel may still contain nonzero RGB values.
 * Reference: https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/image/ColorModel.html
 */
public final class ARGB {
    /** Number of bits used to store each channel. */
    public static final int BITS_PER_CHANNEL = Byte.SIZE;

    /** Mask selecting only the lowest eight bits of an integer. */
    public static final int CHANNEL_MASK = (1 << BITS_PER_CHANNEL) - 1;

    /** Largest value representable by one unsigned eight-bit channel (2^8 - 1). */
    public static final int MAX_CHANNEL_VALUE = CHANNEL_MASK;

    /** Bit position of the blue channel, which occupies the lowest eight bits. */
    public static final int BLUE_SHIFT = 0;
    /** Bit position of the green channel in Java ARGB. */
    public static final int GREEN_SHIFT = BLUE_SHIFT + BITS_PER_CHANNEL;
    /** Bit position of the red channel in Java ARGB. */
    public static final int RED_SHIFT = GREEN_SHIFT + BITS_PER_CHANNEL;
    /** Bit position of the alpha channel in Java ARGB. */
    public static final int ALPHA_SHIFT = RED_SHIFT + BITS_PER_CHANNEL;

    /** Mask retaining only the eight opacity bits of a packed pixel. */
    public static final int ALPHA_MASK = CHANNEL_MASK << ALPHA_SHIFT;
    /** Mask retaining only alpha and green. */
    public static final int ALPHA_GREEN_MASK = ALPHA_MASK | (CHANNEL_MASK << GREEN_SHIFT);

    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     */
    private ARGB() {}

    /**
     * Reads the opacity of a pixel without interpreting its RGB values.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param pixel packed ARGB integer
     * @return opacity from 0 (invisible) to MAX_CHANNEL_VALUE (opaque)
     */
    public static int getAlpha(int pixel) {
        // An unsigned right shift fills the vacated high bits with zeros, so
        // even a negative packed integer yields an opacity between 0 and 255.
        return pixel >>> ALPHA_SHIFT;
    }

    /**
     * Reads the red channel of a packed pixel.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param pixel packed ARGB integer
     * @return red value in [0, 255]
     */
    public static int getRed(int pixel) {
        return getChannelValue(pixel, RED_SHIFT);
    }

    /**
     * Reads the green channel of a packed pixel.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param pixel packed ARGB integer
     * @return green value in [0, 255]
     */
    public static int getGreen(int pixel) {
        return getChannelValue(pixel, GREEN_SHIFT);
    }

    /**
     * Reads the blue channel of a packed pixel.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param pixel packed ARGB integer
     * @return blue value in [0, 255]
     */
    public static int getBlue(int pixel) {
        return pixel & CHANNEL_MASK;
    }

    /**
     * Reads one of the four channels using its bit position in Java's ARGB format.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param pixel packed ARGB integer
     * @param shift one of ALPHA_SHIFT, RED_SHIFT, GREEN_SHIFT or BLUE_SHIFT
     * @return channel value in [0, 255]
     */
    public static int getChannelValue(int pixel, int shift) {
        // Move the requested channel to the lowest eight bits. Mask away the
        // remaining channels so they cannot contribute to the returned value.
        return (pixel >>> shift) & CHANNEL_MASK;
    }

    /**
     * Packs four already bounded channel values into Java's ARGB format.
     * Does not clamp or validate values; callers must supply values in [0, 255].
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param alpha opacity
     * @param red red value
     * @param green green value
     * @param blue blue value
     * @return packed ARGB integer; may be negative when the highest bit is set
     */
    public static int packPixel(int alpha, int red, int green, int blue) {
        // Each left shift moves a channel into its own eight-bit slot.
        // OR joins the nonoverlapping slots without changing their values.
        return (alpha << ALPHA_SHIFT) | packRGB(red, green, blue);
    }

    /**
     * Packs three already bounded color values, with all alpha bits zero.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param red red value in [0, 255]
     * @param green green value in [0, 255]
     * @param blue blue value in [0, 255]
     * @return packed RGB bits (not an opaque ARGB pixel)
     */
    public static int packRGB(int red, int green, int blue) {
        return (red << RED_SHIFT) | (green << GREEN_SHIFT) | blue;
    }

    /**
     * Replaces RGB while keeping the original opacity.
     * If opacity is zero, the new RGB values are stored but remain invisible.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param original packed pixel supplying alpha
     * @param rgb packed RGB bits with all alpha bits zero
     * @return packed ARGB pixel with the requested RGB and original alpha
     */
    public static int replaceRGB(int original, int rgb) {
        return (original & ALPHA_MASK) | rgb;
    }

    /**
     * Replaces the red and blue channels without changing green or opacity.
     * See the developer guide, "Shared resources and effect contracts — ARGB".
     * @param original packed ARGB pixel
     * @param red new red value in [0, 255]
     * @param blue new blue value in [0, 255]
     * @return packed ARGB pixel retaining the original alpha and green
     */
    public static int replaceRedAndBlue(int original, int red, int blue) {
        // Keep the two unchanged slots and fill the two emptied slots.
        return (original & ALPHA_GREEN_MASK) | (red << RED_SHIFT) | blue;
    }
}
