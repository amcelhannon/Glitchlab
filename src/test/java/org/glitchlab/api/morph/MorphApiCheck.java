package org.glitchlab.api.morph;

import org.glitchlab.api.generation.InterpolationMode;

import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.EffectParameterPolicies;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.EffectStep;
import org.glitchlab.effects.RGBSplitEffect;
import org.glitchlab.internal.morph.MorphTrajectory;
import org.glitchlab.internal.morph.VoronoiRaster;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.Executors;

/** Public contract checks, including random access, input isolation and composition. */
public final class MorphApiCheck {
    /** Prevents construction of this static verification utility.
     */
    private MorphApiCheck() { }
    /** Exercises standalone and composed morph preparation, replay, parameter validation and endpoint ownership.
     * @throws Exception if verification setup or execution fails
     */
    public static void run() throws Exception {
        var d = VoronoiMorphParameters.defaults();
        check(d.attraction() == 1 && d.repulsion() == 1.5 && d.alignment() == .6, "approved D");
        check(d.strategy() == VoronoiMorphParameters.Strategy.HYBRID && d.proximity() == .025, "matching defaults");
        var source = new BufferedImage(13, 8, BufferedImage.TYPE_INT_ARGB);
        var target = new BufferedImage(8, 9, BufferedImage.TYPE_INT_ARGB);
        var random = new SplittableRandom(71);
        for (var image : List.of(source, target)) {
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) image.setRGB(x,y,random.nextInt());
        }
        source.setRGB(0,0,0x00123456);
        int[] original = pixels(source), targetBefore = pixels(target);
        var plan = VoronoiMorph.prepareMorphPlan(source, target, d, 4172);
        check(plan.gridWidth() == 13 && plan.gridHeight() == 8 && plan.outputWidth() == 13 && plan.outputHeight() == 8, "source-sized output");
        check(Arrays.equals(original,pixels(source)) && Arrays.equals(targetBefore,pixels(target)), "inputs unchanged");
        int[] map = plan.copySourceIndicesByTarget(), sorted = map.clone(); Arrays.sort(sorted);
        for (int i = 0; i < map.length; i++) check(sorted[i] == i, "permutation");
        var start = plan.renderAtProgress(0); var end = plan.renderAtProgress(1);
        for (int y = 0; y < start.getHeight(); y++) for (int x = 0; x < start.getWidth(); x++) {
            int index = y * 13 + x;
            check(start.getRGB(x,y) == original[index], "source endpoint");
            check(end.getRGB(x,y) == original[map[index]], "target endpoint");
        }
        int[] mid = pixels(plan.renderAtProgress(.37));
        source.setRGB(0,0,0); target.setRGB(0,0,0); map[0] = -1; start.setRGB(0,0,0);
        check(Arrays.equals(mid,pixels(plan.renderAtProgress(.37))) && plan.copySourceIndicesByTarget()[0]>=0, "defensive ownership");
        check(plan.renderAtProgress(0).getRGB(0,0)==original[0], "hidden RGB retained");
        var configuration = new VoronoiMorphEffect.MorphConfiguration(d, "target", 0, 0,
                VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                morphKeyframe(configuration, 0, 0, false), morphKeyframe(configuration, 2, 1, true),
                morphKeyframe(configuration, 2.5, .25, true), morphKeyframe(configuration, 3, 1, false),
                morphKeyframe(configuration, 5, 0, true), morphKeyframe(configuration, 6, 0, false),
                morphKeyframe(configuration, 7, 1, false)));
        check(trajectory.evaluateParametersAtTime(1).progress() == .5
                && trajectory.evaluateParametersAtTime(2.49).progress() == 1
                && trajectory.evaluateParametersAtTime(2.5).progress() == .25
                && trajectory.evaluateParametersAtTime(3).progress() == 1
                && trajectory.evaluateParametersAtTime(4).progress() == .5
                && trajectory.evaluateParametersAtTime(5).progress() == 0
                && trajectory.evaluateParametersAtTime(6.5).progress() == .5
                && trajectory.evaluateParametersAtTime(8).progress() == 1, "trajectory, reverse and flicker");
        check(Arrays.equals(pixels(plan.renderAtProgress(trajectory.evaluateParametersAtTime(1).progress())),
                pixels(plan.renderAtProgress(trajectory.evaluateParametersAtTime(4).progress()))), "reversed exact replay");
        var steps = List.<EffectStep<?>>of(new EffectStep<>(new RGBSplitEffect(),new RGBSplitEffect.Parameters(.02,0),new EffectContext(123,.25)));
        var morphFrame = plan.renderAtProgress(trajectory.evaluateParametersAtTime(1).progress());
        int[] beforeComposition = pixels(morphFrame);
        var expectedComposition = new RGBSplitEffect().apply(morphFrame,
                new RGBSplitEffect.Parameters(.02, 0), new EffectContext(123, .25));
        var composed = EffectPipeline.apply(morphFrame, steps);
        check(Arrays.equals(pixels(composed), pixels(expectedComposition)), "stack integration against direct renderer");
        check(Arrays.equals(beforeComposition, pixels(morphFrame)), "composition leaves morph frame unchanged");
        check(composed.getRaster().getDataBuffer() != morphFrame.getRaster().getDataBuffer(), "composition owns output");
        try(var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(()->pixels(plan.renderAtProgress(.37))); var b = pool.submit(()->pixels(plan.renderAtProgress(.37)));
            check(Arrays.equals(a.get(),mid) && Arrays.equals(b.get(),mid), "concurrent rendering");
        }
        for(var fit : VoronoiMorphParameters.Fit.values()) {
            var p = new VoronoiMorphParameters(20,fit,d.strategy(),0,0,1,1.5,.6);
            var small = VoronoiMorph.prepareMorphPlan(source,target,p,3);
            check(small.gridWidth()*small.gridHeight() <= 20, "cell budget");
            check(small.renderAtProgress(.37).getWidth() == source.getWidth()
                    && small.renderAtProgress(.37).getHeight() == source.getHeight(), "reduced grid retains source resolution");
        }
        rejects(()->plan.renderAtProgress(Double.NaN));
        rejects(() -> EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                morphKeyframe(configuration, 0, 0, false), morphKeyframe(configuration, 0, 1, false))));
        checkEndpointFastPath();
        rejects(()->plan.renderAtProgress(Double.POSITIVE_INFINITY));
        rejects(()->plan.renderAtProgress(-.01));
        rejects(()->plan.renderAtProgress(1.01));
        rejects(() -> trajectory.evaluateParametersAtTime(Double.NaN));
        System.out.println("Prepared morph API: approved defaults, ownership, exact endpoints, replay, timeline, composition and concurrent rendering passed.");
    }
    /** Checks direct cell expansion against both a pixel-index oracle and general rasterization. */
    private static void checkEndpointFastPath() {
        int cases = 0;
        for (int[] shape : new int[][]{{1,1},{1,7},{7,1},{3,4},{4,3}}) {
            int width = shape[0], height = shape[1], count = width * height;
            for (int scale : new int[]{1,2,5}) {
                int[] assignment = new int[count], colors = new int[count];
                var random = new SplittableRandom(71);
                for (int i = 0; i < count; i++) {
                    assignment[i] = count - 1 - i;
                    colors[i] = random.nextInt();
                }
                colors[0] = 0x00123456;
                var defaults = VoronoiMorphParameters.defaults();
                var parameters = new VoronoiMorphParameters(count, defaults.fit(), defaults.strategy(),
                        0, 0, 1, 0, 0);
                var trajectory = MorphTrajectory.simulateMorphTrajectory(width, height, assignment, 2,
                        new MorphTrajectory.MotionMultipliers(1, 0, 0));
                var plan = new VoronoiMorphPlan(parameters, 17, trajectory, width * scale, height * scale, assignment, colors);
                int[] originalColors = colors.clone(), originalAssignment = assignment.clone();
                Arrays.fill(assignment, -1);
                Arrays.fill(colors, 0);
                check(plan.parameters().equals(parameters) && plan.seed() == 17, "prepared metadata");
                check(Arrays.equals(originalAssignment, plan.copySourceIndicesByTarget()), "constructor assignment snapshot");
                for (int endpoint = 0; endpoint <= 1; endpoint++) {
                    var frame = plan.renderAtProgress(endpoint);
                    check(frame.getWidth() == width * scale && frame.getHeight() == height * scale
                            && frame.getType() == BufferedImage.TYPE_INT_ARGB, "endpoint dimensions and type");
                    for (int y = 0; y < frame.getHeight(); y++) {
                        for (int x = 0; x < frame.getWidth(); x++) {
                            int cell = y / scale * width + x / scale;
                            int site = endpoint == 0 ? cell : originalAssignment[cell];
                            check(frame.getRGB(x,y) == originalColors[site], "endpoint pixel oracle");
                        }
                    }
                    var positions = trajectory.interpolatePositionsAtProgress(endpoint);
                    var raster = VoronoiRaster.renderToDimensions(width, height, width * scale, height * scale, originalColors, positions[0], positions[1]);
                    check(Arrays.equals(pixels(frame), pixels(raster)), "endpoint fast path agrees with general raster");
                    frame.setRGB(0, 0, ~frame.getRGB(0, 0));
                    check(Arrays.equals(pixels(plan.renderAtProgress(endpoint)), pixels(raster)), "endpoint output isolation");
                    cases++;
                }
            }
        }
        System.out.println("Prepared morph endpoint oracle and general raster comparisons: " + cases + " passed.");
    }

    /** Builds a progress target while sharing the immutable preparation settings.
     * @param configuration fixed morph preparation configuration
     * @param time evaluation time in seconds
     * @param progress reference progress values or normalized progress
     * @param hold whether to use the HOLD transition
     * @return typed progress keyframe
     */
    private static Keyframe<VoronoiMorphEffect.Parameters> morphKeyframe(
            VoronoiMorphEffect.MorphConfiguration configuration, double time, double progress, boolean hold) {
        return new Keyframe<>(time, new VoronoiMorphEffect.Parameters(configuration, progress),
                hold ? InterpolationMode.HOLD : InterpolationMode.LINEAR);
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i){return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth());}
    /** Fails the verification immediately when its condition is false.
     * @param b assertion result
     * @param name diagnostic identifying the case
     */
    private static void check(boolean b,String name){if(!b)throw new AssertionError(name);}
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param r operation expected to fail
     */
    private static void rejects(Runnable r){try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("Expected rejection");}
}
