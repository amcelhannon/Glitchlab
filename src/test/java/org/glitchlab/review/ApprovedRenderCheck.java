package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.HorizontalTearEffect;
import org.glitchlab.effects.NoiseEffect;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Fixed fingerprints of the approved noise and tear renderers, plus direct behavioral checks. */
public final class ApprovedRenderCheck {
    /** Prevents construction of this static verification utility.
     */
    private ApprovedRenderCheck() {}

    /** Runs fingerprint and behavior regression checks for the approved noise and horizontal tear fixtures.
     * @throws Exception if verification setup or execution fails
     */
    public static void run() throws Exception {
        noiseFingerprints();
        tearFingerprints();
        noiseBehavior();
        tearBehavior();
        System.out.println("Approved noise/tear checks passed: 160 baseline frames and direct behavior checks");
    }

    /** Checks fixed noise render fingerprints against the approved digests.
     * @throws Exception if verification setup or execution fails
     */
    private static void noiseFingerprints() throws Exception {
        var effect = new NoiseEffect();
        var input = noiseFixture();
        double[] strengths = {0, .35, .65, 1};
        // Reference fingerprints cover opacity-weighted averaging of translucent pixels.
        String[] expected = {
                "efe95d3f487a4b4fa406e4475940b6e17e8a923955b6e621657aab4e6e89a328",
                "8bde9001b7587f37640637c4a589df84de8d00217f9116fdb17bad21d5b88ff5",
                "1075b0f79e76a76984b8600bca2abc72f33590d24d1810d70b292c8af08e61b4",
                "fbc733182b29ce831f9419c01d388ae057b0f54d2fb3c3752fb9185998a774f3"
        };
        for (int i = 0; i < strengths.length; i++) {
            var digest = MessageDigest.getInstance("SHA-256");
            var settings = new NoiseEffect.Parameters(120, .7, 85/255.0, true, strengths[i]);
            for (double time : new double[]{0, 1.25, 9, .125}) {
                append(digest, effect.apply(input, settings, new EffectContext(4172, time)));
            }
            verify(digest, expected[i], "noise blend " + strengths[i]);
        }
    }

    /** Checks fixed horizontal-tear render fingerprints against the approved digests.
     * @throws Exception if verification setup or execution fails
     */
    private static void tearFingerprints() throws Exception {
        var effect = new HorizontalTearEffect();
        int[][] sizes = {{80, 60}, {31, 13}, {1, 1}, {1, 81}, {81, 1}, {587, 396}};
        String[] expected = {
                "aa9a61313df5022eeeec54701904a24db5d9187e81bd9ae63fe6c4f3ed24a1bf",
                "25c07f657a47e2a642a99d1ab967745a4b96bb2487da0cda54bc66711e18766b",
                "d3c539a0b378031bf665e614aa8b5b5e120feb120811c1338da10728f7310ec9",
                "eba41018e4276a6c126cd19a14bbb9278d8995ee0fcf48958320d3dd696b8248",
                "44493522cc5b15b97a232eca262d275a8732663f3300c17ebe9bca1f8c4f4af8",
                "d42ec297f90373d16ef1dce699b4703f04cfa46b146f297bfe4d171259ab23c5"
        };
        for (int i = 0; i < sizes.length; i++) {
            var input = tearFixture(sizes[i][0], sizes[i][1]);
            var digest = MessageDigest.getInstance("SHA-256");
            for (long seed : new long[]{4172, 7}) {
                for (double time : new double[]{0, 1.25}) {
                    for (double height : new double[]{.05, 1.0 / 6, .50}) {
                        for (double shift : new double[]{.03, .10}) {
                            var settings = new HorizontalTearEffect.Parameters(60, .2, shift, height, HorizontalTearEffect.DisplacementProfile.DECREASING);
                            append(digest, effect.apply(input, settings, new EffectContext(seed, time)));
                        }
                    }
                }
            }
            verify(digest, expected[i], "tear " + input.getWidth() + "x" + input.getHeight());
        }
    }

    /** Creates the deterministic color and transparency fixture for noise fingerprint comparisons.
     * @return independent deterministic fixture
     */
    private static BufferedImage noiseFixture() {
        var image = new BufferedImage(587, 396, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int alpha = (x * 37 + y * 13) & 255;
                int rgb = (x * 15361 + y * 70307) & 0xffffff;
                image.setRGB(x, y, (alpha << 24) | rgb);
            }
        }
        return image;
    }

    /** Creates the patterned tear fixture with the requested dimensions.
     * @param width width in pixels
     * @param height height in pixels
     * @return independent patterned fixture
     */
    private static BufferedImage tearFixture(int width, int height) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int alpha = (x * 13 + y * 31) & 255;
                int red = (x * 67 + y * 7) & 255;
                int green = (x + y * 17) & 255;
                int blue = (x * 23 + y * 71) & 255;
                image.setRGB(x, y, (alpha << 24) | (red << 16) | (green << 8) | blue);
            }
        }
        return image;
    }

    /** Checks approved block-noise behavior independently of the fixed fingerprints.
     */
    private static void noiseBehavior() {
        var effect = new NoiseEffect();
        var input = noiseFixture();
        var context = new EffectContext(4172, 1.25);
        int[] original = pixels(input);
        var full = effect.apply(input, new NoiseEffect.Parameters(120, .7, 85/255.0, true, 1), context);
        var half = effect.apply(input, new NoiseEffect.Parameters(120, .7, 85/255.0, true, .5), context);
        var low = effect.apply(input, new NoiseEffect.Parameters(120, .3, 85/255.0, true, .5), context);
        int[] fullPixels = pixels(full), halfPixels = pixels(half), lowPixels = pixels(low);
        for (int i = 0; i < original.length; i++) {
            check((halfPixels[i] >>> 24) == (original[i] >>> 24), "noise alpha");
            if (lowPixels[i] != original[i]) check(lowPixels[i] == halfPixels[i], "nested noise activation");
            for (int shift = 0; shift <= 16; shift += 8) {
                int a = (original[i] >>> shift) & 255;
                int b = (fullPixels[i] >>> shift) & 255;
                check(((halfPixels[i] >>> shift) & 255) == Math.round((a + b) / 2.0), "noise blend");
            }
        }
        check(Arrays.equals(original, pixels(input)), "noise changed input");
        check(full.getRaster().getDataBuffer() != input.getRaster().getDataBuffer(), "noise aliases input");
        var settings = new NoiseEffect.Parameters(120, .7, 85/255.0, true, .5);
        effect.apply(input, settings, new EffectContext(4172, 9));
        check(Arrays.equals(halfPixels, pixels(effect.apply(input, settings, context))), "noise replay");

        // A known 5x7 ramp with three grid rows has boundaries 0,2,4,7 (x: 0,2,4,5).
        // Zero intensity and full coverage reduce the renderer to block averaging.
        var grid = new BufferedImage(5, 7, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 7; y++) for (int x = 0; x < 5; x++) grid.setRGB(x, y, 0xff000000 | (y * 5 + x));
        var averaged = effect.apply(grid, new NoiseEffect.Parameters(3, 1, 0/255.0, false, 1), context);
        int[] xs = {0, 2, 4, 5}, ys = {0, 2, 4, 7};
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                int mean = ((ys[row] + ys[row + 1] - 1) * 5 + xs[col] + xs[col + 1] - 1) / 2;
                for (int y = ys[row]; y < ys[row + 1]; y++) {
                    for (int x = xs[col]; x < xs[col + 1]; x++) check((averaged.getRGB(x, y) & 255) == mean, "noise grid mean");
                }
            }
        }
    }

    /** Checks approved tear geometry and repeatability independently of the fixed fingerprints.
     */
    private static void tearBehavior() {
        var effect = new HorizontalTearEffect();
        int width = 200, height = 60;
        var ramp = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) ramp.setRGB(x, y, 0xff000000 | x);
        var settings = new HorizontalTearEffect.Parameters(60, .4, .15, 1.0 / 3, HorizontalTearEffect.DisplacementProfile.DECREASING);
        boolean changed = false;
        for (long seed = 0; seed < 12; seed++) {
            int[] signs = new int[height];
            for (int frame = 0; frame < 50; frame++) {
                var result = effect.apply(ramp, settings, new EffectContext(seed, frame / 25.0));
                for (int y = 0; y < height; y++) {
                    int displacement = 100 - (result.getRGB(100, y) & 255);
                    int sign = Integer.signum(displacement);
                    check(Math.abs(displacement) <= 30, "tear displacement bound");
                    check(signs[y] * sign >= 0, "tear priority changed direction");
                    if (sign != 0) {
                        signs[y] = sign;
                        changed = true;
                        int edge = sign > 0 ? 0 : width - 1;
                        check(result.getRGB(edge, y) == ramp.getRGB(edge, y), "exposed tear edge not retained");
                    }
                }
            }
        }
        check(changed, "tear fixture must exercise visible shifts");
        for (var zero : new HorizontalTearEffect.Parameters[]{
                new HorizontalTearEffect.Parameters(60, 0, .10, .50, HorizontalTearEffect.DisplacementProfile.DECREASING),
                new HorizontalTearEffect.Parameters(60, 1, 0, .50, HorizontalTearEffect.DisplacementProfile.DECREASING),
                new HorizontalTearEffect.Parameters(60, 1, .10, 0, HorizontalTearEffect.DisplacementProfile.DECREASING)}) {
            var result = effect.apply(ramp, zero, new EffectContext(1, 0));
            check(Arrays.equals(pixels(ramp), pixels(result)), "inactive tear changed pixels");
            check(result.getRaster().getDataBuffer() != ramp.getRaster().getDataBuffer(), "inactive tear aliases input");
        }
    }

    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Updates the digest with the rendered image pixels in a stable order.
     * @param digest running image fingerprint
     * @param image image under test
     */
    private static void append(MessageDigest digest, BufferedImage image) {
        int[] values = pixels(image);
        var bytes = ByteBuffer.allocate(8 + 4 * values.length);
        bytes.putInt(image.getWidth()).putInt(image.getHeight());
        for (int pixel : values) bytes.putInt(pixel);
        digest.update(bytes.array());
    }

    /** Compares the completed image digest with its recorded hexadecimal fingerprint.
     * @param digest running image fingerprint
     * @param expected expected hexadecimal digest
     * @param label diagnostic identifying the case
     */
    private static void verify(MessageDigest digest, String expected, String label) {
        String actual = HexFormat.of().formatHex(digest.digest());
        check(actual.equals(expected), label + " baseline fingerprint changed: " + actual);
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
