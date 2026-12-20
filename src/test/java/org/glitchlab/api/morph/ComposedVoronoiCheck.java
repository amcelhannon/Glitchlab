package org.glitchlab.api.morph;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import org.glitchlab.api.*;
import org.glitchlab.api.generation.*;
import org.glitchlab.api.stack.*;
import org.glitchlab.internal.morph.*;
import org.glitchlab.api.morph.VoronoiMorphEffect.*;

/** Independent nearest-site reference and actual prepared morph execution checks. */
public final class ComposedVoronoiCheck {
    /** Number of successful assertions in the current run. */
    private static int assertions;

    /** Prevents instantiation of this test utility. */
    private ComposedVoronoiCheck() { }

    /** Exercises arbitrary output grids, both color modes, binary activation and real composition.
     * @throws Exception if a concurrent rendering task fails
     */
    public static void run() throws Exception {
        assertions = 0;
        verifyArbitraryRaster();
        verifyComposition();
        verifyCatalogAndScaleCompatibility();
        System.out.printf("ComposedVoronoiCheck: %d assertions passed%n", assertions);
    }

    /** Compares the bucket search with an exhaustive distance scan, including exact ties. */
    private static void verifyArbitraryRaster() {
        var random = new Random(83);
        for (int test = 0; test < 80; test++) {
            int w = 1 + random.nextInt(7), h = 1 + random.nextInt(6);
            int ow = 1 + random.nextInt(17), oh = 1 + random.nextInt(15);
            int[] colors = new int[w * h];
            float[] x = new float[colors.length], y = new float[colors.length];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = random.nextInt();
                x[i] = test % 2 == 0 ? i % w + .5f : random.nextFloat() * w;
                y[i] = test % 2 == 0 ? i / w + .5f : random.nextFloat() * h;
            }
            same(VoronoiRaster.renderToDimensions(w,h,ow,oh,colors,x,y),
                    reference(w,h,ow,oh,colors,x,y), "arbitrary raster");
            for (int scale : new int[]{1,2,3}) {
                same(VoronoiRaster.renderToDimensions(w,h,w*scale,h*scale,colors,x,y),
                        reference(w,h,w*scale,h*scale,colors,x,y), "integer raster");
            }
        }
        var tie = VoronoiRaster.renderToDimensions(2,1,3,1,new int[]{1,2},
                new float[]{1.5f,.5f},new float[]{.5f,.5f});
        check(tie.getRGB(1,0) == 1, "exact boundary chooses lowest source site index");
        rejects(() -> VoronoiRaster.renderToDimensions(1,1,Integer.MAX_VALUE,2,
                new int[]{0},new float[]{.5f},new float[]{.5f}));
    }

    /** Verifies both real prepared modes, stack ordering, regional preservation and invalid inputs.
     * @throws Exception if concurrent rendering fails
     */
    private static void verifyComposition() throws Exception {
        var source = fixture(13,9,15);
        var target = fixture(7,11,21);
        var incoming = fixture(13,9,42);
        var settings = new VoronoiMorphParameters(24, VoronoiMorphParameters.Fit.CENTER_CROP,
                VoronoiMorphParameters.Strategy.HYBRID,.3,2,1,1.5,.6);
        var fixed = new MorphConfiguration(settings,"target",0,0,ContentMode.FIXED_IMAGE);
        var live = new MorphConfiguration(settings,"target",0,0,ContentMode.LIVE_MAPPING);
        var policy = EffectParameterPolicies.VORONOI_MORPH;
        var definition = policy.getDefinition();
        var trajectory = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0,new Parameters(fixed,0),InterpolationMode.LINEAR),
                new Keyframe<>(2,new Parameters(fixed,1),InterpolationMode.HOLD),
                new Keyframe<>(3,new Parameters(fixed,0),InterpolationMode.HOLD)));
        var activation = new ActivationCurve(List.of(new Keyframe<>(0,1.0,InterpolationMode.HOLD),
                new Keyframe<>(3,0.0,InterpolationMode.HOLD)));
        var first = new EffectStackEntry<>(17,0,trajectory,EffectRegion.FULL_IMAGE,0,activation);
        var second = new EffectStackEntry<>(19,0,policy.createConstantTrajectory(new Parameters(live,.73)),
                new EffectRegion(0,0,.5,1));
        // Preparation references are already resolved; the recipe coordinator will supply these.
        var rendererA = definition.getOrPrepareRenderer(trajectory.keyframes().getFirst().value(),
                new PreparationInputs(source,target,17));
        var rendererB = definition.getOrPrepareRenderer(new Parameters(live,.73),new PreparationInputs(source,target,19));
        var bound = List.<BoundEffect<?>>of(new BoundEffect<>(first,rendererA),new BoundEffect<>(second,rendererB));
        var prepared = PreparedImagesForMorphing.fitImagesToCellGrid(source,target,settings.cellBudget(),settings.fit());
        int w = prepared.source().getWidth(), h = prepared.source().getHeight();
        var assignment = ColorAssignment.assignSourceCellsToTargets(prepared.source(),prepared.target(),
                settings.strategy(),17,settings.proximity(),settings.swapsPerCell());
        var geometry = MorphTrajectory.simulateMorphTrajectory(w,h,assignment,120,
                new MorphTrajectory.MotionMultipliers(settings.attraction(),settings.repulsion(),settings.alignment()));
        int[] fixedColors = readARGBPixels(prepared.source());
        var liveAssignment = ColorAssignment.assignSourceCellsToTargets(prepared.source(),prepared.target(),
                settings.strategy(),19,settings.proximity(),settings.swapsPerCell());
        var liveGeometry = MorphTrajectory.simulateMorphTrajectory(w,h,liveAssignment,120,
                new MorphTrajectory.MotionMultipliers(settings.attraction(),settings.repulsion(),settings.alignment()));
        int[] before = readARGBPixels(incoming);
        // Reference inputs may change after preparation; the prepared renderer retains no image storage.
        source.setRGB(0,0,0); target.setRGB(0,0,0);
        for (double time : new double[]{0,.5,2,2.5,1,3,0}) {
            var steps = EffectStepFactory.createBoundEffectStepsAtTime(bound,time);
            check(steps.size() == (time < 3 ? 2 : 1), "binary bypass");
            BufferedImage stage = incoming;
            if (time < 3) {
                var positions = geometry.interpolatePositionsAtProgress(trajectory.evaluateParametersAtTime(time).progress());
                stage = reference(w,h,13,9,fixedColors,positions[0],positions[1]);
                same(rendererA.apply(incoming,trajectory.evaluateParametersAtTime(time),new EffectContext(17,time)),stage,"captured colors");
            }
            var sampled = PreparedImagesForMorphing.fitImageToGrid(stage,w,h,VoronoiMorphParameters.Fit.STRETCH);
            var livePositions = liveGeometry.interpolatePositionsAtProgress(.73);
            var transformed = reference(w,h,13,9,readARGBPixels(sampled),livePositions[0],livePositions[1]);
            var expected = new BufferedImage(13,9,BufferedImage.TYPE_INT_ARGB);
            for (int y=0;y<9;y++) for (int x=0;x<13;x++) {
                expected.setRGB(x,y,(x+.5)/13 < .5 ? transformed.getRGB(x,y) : stage.getRGB(x,y));
            }
            var actual = EffectPipeline.apply(incoming,steps);
            same(actual,expected,"real prepared order and region");
            check(actual != incoming && Arrays.equals(before,readARGBPixels(incoming)),"independent source and result");
        }
        check(EffectCatalog.getRandomEffectCandidates().size() == 14 && !EffectCatalog.getRandomEffectCandidates().contains(definition),
                "ordinary random selection unchanged");
        rejects(() -> new EffectStackEntry<>(1,0,trajectory,EffectRegion.FULL_IMAGE,0,ActivationCurve.createFadeIn(0,1)));
        rejects(() -> new EffectStackEntry<>(1,0,trajectory,EffectRegion.FULL_IMAGE,0,
                new ActivationCurve(List.of(new Keyframe<>(0,.5,InterpolationMode.HOLD)))));
        rejects(() -> policy.createParameterTrajectory(List.of(new Keyframe<>(0,new Parameters(fixed,0),InterpolationMode.HOLD),
                new Keyframe<>(1,new Parameters(live,1),InterpolationMode.HOLD))));
        rejects(() -> rendererA.apply(incoming,new Parameters(live,1),new EffectContext(17,0)));
        rejects(() -> rendererA.apply(fixture(12,9,42),new Parameters(fixed,1),new EffectContext(17,0)));
        rejects(() -> new Parameters(fixed,Double.NaN));
        check(definition.createResolvedParameters(ParameterChoices.preferred().withManual(EffectCatalog.MORPH_CONFIGURATION,fixed)
                .withManual(EffectCatalog.MORPH_PROGRESS,.4),17,SamplingOptions.defaults()).equals(new Parameters(fixed,.4)),
                "manual typed parameter resolution");
        rejects(definition::createPreferredParameters);
        // Two independent rendering workspaces on the same immutable prepared resources.
        var expected = EffectPipeline.apply(incoming,EffectStepFactory.createBoundEffectStepsAtTime(bound,.75));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> EffectPipeline.apply(incoming,EffectStepFactory.createBoundEffectStepsAtTime(bound,.75)));
            var b = pool.submit(() -> EffectPipeline.apply(incoming,EffectStepFactory.createBoundEffectStepsAtTime(bound,.75)));
            same(a.get(),expected,"concurrent first");
            same(b.get(),expected,"concurrent second");
        }
    }

    /**
     * Checks complete catalog discovery, unchanged automatic selection and canonical
     * composed scale. Explicit settings remain subject to technical validation;
     * the original standalone settings and output resolution are preserved.
     */
    private static void verifyCatalogAndScaleCompatibility() {
        var definitions = EffectCatalog.getAllEffectDefinitions();
        var policies = EffectParameterPolicies.getAllParameterPolicies();
        check(definitions.size() == 16 && definitions.stream().distinct().count() == 16,
                "all definitions including Voronoi");
        check(policies.stream().map(EffectParameterPolicy::getDefinition).toList().equals(definitions),
                "definition and policy catalog order agrees");
        check(definitions.getLast() == EffectCatalog.VORONOI_MORPH, "manual morph discoverable");
        var previousCandidates = List.<EffectDefinition<?>>of(EffectCatalog.SCANLINES, EffectCatalog.NOISE,
                EffectCatalog.HORIZONTAL_TEAR, EffectCatalog.RGB_SPLIT, EffectCatalog.DEAD_PIXEL,
                EffectCatalog.BLOCK_CORRUPTION, EffectCatalog.VHS_ROLL, EffectCatalog.JITTER,
                EffectCatalog.SIGNAL_DROPOUT, EffectCatalog.CHROMATIC_SMEAR, EffectCatalog.PIXEL_SORT,
                EffectCatalog.BIT_DEPTH_REDUCTION, EffectCatalog.CHROMA_SUBSAMPLING,
                EffectCatalog.COMPRESSION_ARTIFACT);
        check(EffectCatalog.getRandomEffectCandidates().equals(previousCandidates), "previous candidate order unchanged");
        for (long seed = -100; seed <= 100; seed++) {
            check(EffectCatalog.selectRandomEffect(seed) == previousCandidates.get(new Random(seed).nextInt(previousCandidates.size())),
                    "seeded automatic effect selection unchanged");
        }
        var policy = EffectParameterPolicies.VORONOI_MORPH;
        rejects(() -> policy.sampleParameters(1));
        rejects(() -> policy.getDefinition().sampleParameters(1));
        rejects(() -> policy.createParameterTrajectory(1, List.of(0.0, 1.0)));
        var settings = new VoronoiMorphParameters(24, VoronoiMorphParameters.Fit.CENTER_CROP,
                VoronoiMorphParameters.Strategy.HYBRID, .3, 2, 1, 1.5, .6);
        var a = new MorphConfiguration(settings, "target", 0, 0, ContentMode.FIXED_IMAGE);
        check(a.preparation().equals(settings), "preparation settings retained unchanged");
        var trajectory = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0, new Parameters(a, 0), InterpolationMode.LINEAR),
                new Keyframe<>(1, new Parameters(a, 1), InterpolationMode.HOLD)));
        check(trajectory.evaluateParametersAtTime(.5).equals(new Parameters(a, .5)), "shared physical settings compatible");
        check(!policy.isWithinArtisticRanges(new Parameters(a, .5)),
                "manual progress is not automatic strength");
        var source = fixture(13, 9, 15);
        var target = fixture(7, 11, 21);
        var renderer = policy.getDefinition().getOrPrepareRenderer(new Parameters(a, 0),
                new PreparationInputs(source, target, 17));
        var plan = VoronoiMorph.prepareMorphPlan(source, target, settings, 17);
        check(plan.outputWidth() == source.getWidth() && plan.outputHeight() == source.getHeight(),
                "standalone output retains source dimensions");
        for (double progress : new double[]{0, .13, .4, .9, 1}) {
            same(plan.renderAtProgress(progress),
                    renderer.apply(source, new Parameters(a, progress), new EffectContext(17, 0)),
                    "standalone and fixed-image composition share preparation and rendering");
        }
        var changedBudget = new VoronoiMorphParameters(25, settings.fit(), settings.strategy(),
                settings.proximity(), settings.swapsPerCell(), settings.attraction(), settings.repulsion(),
                settings.alignment());
        for (var incompatible : List.of(
                new MorphConfiguration(changedBudget, "target", 0, 0, ContentMode.FIXED_IMAGE),
                new MorphConfiguration(settings, "other", 0, 0, ContentMode.FIXED_IMAGE),
                new MorphConfiguration(settings, "target", 1, 0, ContentMode.FIXED_IMAGE),
                new MorphConfiguration(settings, "target", 0, 1, ContentMode.FIXED_IMAGE),
                new MorphConfiguration(settings, "target", 0, 0, ContentMode.LIVE_MAPPING))) {
            rejects(() -> policy.createParameterTrajectory(List.of(
                    new Keyframe<>(0, new Parameters(a, 0), InterpolationMode.HOLD),
                    new Keyframe<>(1, new Parameters(incompatible, 1), InterpolationMode.HOLD))));
            rejects(() -> renderer.apply(source, new Parameters(incompatible, 1), new EffectContext(17, 0)));
        }
    }

    /** Exhaustive nearest-site reference, scanning source indices in ascending order.
     * @param w grid width in cells
     * @param h grid height in cells
     * @param ow output width in pixels
     * @param oh output height in pixels
     * @param colors packed source-site colors
     * @param x site x positions in grid units
     * @param y site y positions in grid units
     * @return independent reference raster
     */
    private static BufferedImage reference(int w,int h,int ow,int oh,int[] colors,float[] x,float[] y) {
        var image = new BufferedImage(ow,oh,BufferedImage.TYPE_INT_ARGB);
        for (int row=0;row<oh;row++) for (int col=0;col<ow;col++) {
            double qx=(2.0*col+1)*w/(2.0*ow), qy=(2.0*row+1)*h/(2.0*oh);
            double best=Double.POSITIVE_INFINITY; int site=-1;
            for (int i=0;i<colors.length;i++) {
                double dx=x[i]-qx,dy=y[i]-qy,d=dx*dx+dy*dy;
                if (d<best) {best=d;site=i;}
            }
            image.setRGB(col,row,colors[site]);
        }
        return image;
    }

    /** Creates a deterministic image with arbitrary packed ARGB values.
     * @param w image width
     * @param h image height
     * @param seed fixture seed
     * @return independent fixture image
     */
    private static BufferedImage fixture(int w,int h,long seed) {
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        var random=new Random(seed);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) image.setRGB(x,y,random.nextInt());
        return image;
    }

    /** Reads packed colors in row-major order.
     * @param image image to read
     * @return independent ARGB array
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
    }

    /** Checks dimensions and every packed color.
     * @param actual actual image
     * @param expected reference image
     * @param message failure description
     */
    private static void same(BufferedImage actual,BufferedImage expected,String message) {
        check(actual.getWidth()==expected.getWidth() && actual.getHeight()==expected.getHeight()
                && Arrays.equals(readARGBPixels(actual),readARGBPixels(expected)),message);
    }

    /** Checks rejection before rendering or preparation where applicable.
     * @param action operation that must reject an invalid argument
     */
    private static void rejects(Runnable action) {
        try {action.run();} catch(IllegalArgumentException expected) {assertions++;return;}
        throw new AssertionError("Invalid argument accepted");
    }

    /** Records a checked condition.
     * @param condition condition expected to be true
     * @param message failure description
     */
    private static void check(boolean condition,String message) {
        if(!condition) throw new AssertionError(message);
        assertions++;
    }
}
