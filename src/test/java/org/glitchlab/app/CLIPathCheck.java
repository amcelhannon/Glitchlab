package org.glitchlab.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import javax.imageio.ImageIO;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.EffectStack;

/** Verifies project-relative console access, directory protection and explicit API path parity. */
public final class CLIPathCheck {
    /** Prevents instantiation of the regression suite. */
    private CLIPathCheck() { }

    /** Runs path tests in a disposable workspace on the working directory's filesystem.
     * @throws IOException if a test fixture cannot be created or accessed
     */
    public static void run() throws IOException {
        Path working = Path.of("").toRealPath();
        Path workspace = Files.createTempDirectory(working, "glitch-path-check-").toRealPath();
        try {
            Path project = Files.createDirectory(workspace.resolve("project with spaces"));
            Files.writeString(project.resolve("pom.xml"), "fixture");
            Path input = Files.createDirectory(project.resolve("input"));
            var image = new BufferedImage(32, 24, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(2, 3, 0xff123456);
            Path source = input.resolve("a.png");
            RecipeExporter.writeImage(image, source);
            Path nested = Files.createDirectory(input.resolve("nested"));
            Path frame = Files.copy(source, nested.resolve("01.png"));
            Files.copy(source, nested.resolve("02.png"));
            Path outside = Files.copy(source, workspace.resolve("outside.png"));
            verifyProjectLocation(workspace, project);
            verifyInputPaths(project, source, frame, outside);
            verifyRelativeConsoleOutput(project, workspace, outside);
            verifyLinks(project, workspace, outside);
            verifyExplicitAPI(working, workspace, source);
            System.out.println("CLI project location, relative paths, directory protection and API path parity passed");
        } finally {
            try (var entries = Files.walk(workspace)) {
                for (Path path : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    /** Checks fixed build layouts and validates that an unrelated directory is never searched.
     * @param workspace isolated parent directory
     * @param project project containing POM and input
     * @throws IOException if a path cannot be resolved
     */
    private static void verifyProjectLocation(Path workspace, Path project) throws IOException {
        Path classes = Files.createDirectories(project.resolve("target/classes"));
        Path jar = Files.writeString(project.resolve("target/glitch-lab.jar"), "fixture");
        Path ide = Files.createDirectories(project.resolve("out/production/glitch-lab"));
        Path unrelatedCode = Files.createDirectory(workspace.resolve("classes"));
        for (Path location : List.of(classes, jar, ide)) {
            require(OutputWorkspace.locateCLIProjectDirectory(location, workspace).equals(project),
                    "build location must take precedence over the launch directory");
        }
        require(OutputWorkspace.locateCLIProjectDirectory(unrelatedCode, project).equals(project),
                "direct launch-directory fallback");
        rejects(() -> OutputWorkspace.locateCLIProjectDirectory(unrelatedCode, workspace));
        rejects(() -> OutputWorkspace.locateCLIProjectDirectory(unrelatedCode, project.resolve("input")));
    }

    /** Exercises portable path separators, missing files, traversal and absolute path rejection.
     * @param project project containing test inputs
     * @param source source image
     * @param nested nested image
     * @param outside image outside the project
     * @throws IOException if a valid path cannot be resolved
     */
    private static void verifyInputPaths(Path project, Path source, Path nested, Path outside) throws IOException {
        require(OutputWorkspace.resolveInputPath(project, "a.png").equals(source), "default filename");
        require(OutputWorkspace.resolveInputPath(project, "nested/01.png").equals(nested), "nested path");
        require(OutputWorkspace.resolveInputPath(project, "nested\\01.png").equals(nested), "Windows separators");
        for (String rejected : List.of(source.toString(), outside.toString(), "../outside.png",
                "nested/../../outside.png", "..\\outside.png", "C:/outside.png", "C:outside.png",
                "\\\\server\\share\\outside.png", "missing.png")) {
            rejects(() -> OutputWorkspace.resolveInputPath(project, rejected));
        }
    }

    /** Drives a real comparison and recipe reload, checking relative results and error messages.
     * @param project selected CLI project
     * @param workspace isolated workspace
     * @param outside image that may not be selected by the CLI
     * @throws IOException if fixtures or output cannot be read
     */
    private static void verifyRelativeConsoleOutput(Path project, Path workspace, Path outside) throws IOException {
        String comparison = runConsole(project, String.join("\n", "6", "missing.png", outside.toString(),
                "../outside.png", "a.png", "1", "42", "43", "n", ""));
        require(comparison.contains("File or directory not found: input/missing.png"), "relative missing-file diagnostic");
        require(comparison.contains("Enter a relative path inside input/"), "absolute selection rejected");
        require(comparison.contains("Path must remain inside input/"), "traversal rejected");
        require(comparison.contains("Generation complete. Saved to: output/"), "relative comparison result");
        require(!comparison.contains(workspace.toString()), "comparison exposed a machine path");
        require(Files.isRegularFile(project.resolve("output/comparison.png")), "comparison saved in project");

        Path recipe = project.resolve("input/nested/recipe.json");
        Files.writeString(recipe, RecipeJsonCodec.encodeRecipe(new Recipe("source", new EffectStack())));
        String reloaded = runConsole(project, String.join("\n", "7", "nested/recipe.json", "1", "1",
                "nested", "24", "0", "n", ""));
        require(reloaded.contains("Generation complete. Saved to: output/"), "relative recipe and sequence binding");
        require(!reloaded.contains(workspace.toString()), "recipe load exposed a machine path");
        require(Files.isRegularFile(project.resolve("output/frame-000000.png")), "sequence preview saved in project");
        String externalError = OutputWorkspace.describeCLIError(project, new IOException("Cannot run C:\\Tools\\missing.exe"));
        require(!externalError.contains("C:\\Tools"), "external tool diagnostic exposed a machine path");
    }

    /** Exercises linked input entries, input root and output root where the OS permits links.
     * @param project CLI project
     * @param workspace isolated workspace
     * @param outside protected external file
     * @throws IOException if fixtures or protection checks fail
     */
    private static void verifyLinks(Path project, Path workspace, Path outside) throws IOException {
        Path input = project.resolve("input");
        Path linkedFrame = input.resolve("nested/03.png");
        try { Files.createSymbolicLink(linkedFrame, outside); }
        catch (UnsupportedOperationException unsupported) {
            System.out.println("Symbolic-link checks skipped: filesystem does not support links");
            return;
        } catch (FileSystemException unavailable) {
            if (!System.getProperty("os.name").startsWith("Windows")) throw unavailable;
            System.out.println("Symbolic-link checks skipped: Windows did not permit link creation");
            return;
        }
        rejects(() -> OutputWorkspace.resolveInputPath(project, "nested/03.png"));
        rejects(() -> MediaSources.listImageSequencePaths(input.resolve("nested"), false));
        Files.delete(linkedFrame);
        Path secondProject = Files.createDirectory(workspace.resolve("linked-project"));
        Files.writeString(secondProject.resolve("pom.xml"), "fixture");
        Files.createSymbolicLink(secondProject.resolve("input"), input);
        rejects(() -> OutputWorkspace.locateCLIProjectDirectory(workspace.resolve("classes"), secondProject));
        rejects(() -> OutputWorkspace.resolveInputPath(secondProject, "a.png"));
        Files.delete(secondProject.resolve("input"));
        Files.createDirectory(secondProject.resolve("input"));
        Files.createSymbolicLink(secondProject.resolve("output"), workspace);
        rejects(() -> OutputWorkspace.prepareCLIOutputDirectory(secondProject, List.of()));
        require(Files.isRegularFile(outside), "linked output damaged external file");
    }

    /** Verifies the same still and animation through relative and absolute explicit API paths.
     * @param working JVM working directory
     * @param workspace isolated workspace
     * @param source source image
     * @throws IOException if an API export fails
     */
    private static void verifyExplicitAPI(Path working, Path workspace, Path source) throws IOException {
        var recipe = new Recipe("source", new EffectStack());
        for (boolean animated : List.of(false, true)) {
            Path absoluteDestination = workspace.resolve(animated ? "absolute-animation" : "absolute-still");
            Path relativeDestination = working.relativize(workspace.resolve(animated ? "relative-animation" : "relative-still"));
            Map<String, Path> absolute = Map.of("source", source);
            Map<String, Path> relative = Map.of("source", working.relativize(source));
            Path first = animated
                    ? Main.exportAnimation(recipe, absolute, Map.of(), 24, false, VideoFormat.NONE, absoluteDestination, false)
                    : Main.exportStillFrame(recipe, absolute, Map.of(), 0, absoluteDestination, false);
            Path second = animated
                    ? Main.exportAnimation(recipe, relative, Map.of(), 24, false, VideoFormat.NONE, relativeDestination, false)
                    : Main.exportStillFrame(recipe, relative, Map.of(), 0, relativeDestination, false);
            BufferedImage a = ImageIO.read(first.resolve("frame-000000.png").toFile());
            BufferedImage b = ImageIO.read(second.resolve("frame-000000.png").toFile());
            require(Arrays.equals(a.getRGB(0, 0, a.getWidth(), a.getHeight(), null, 0, a.getWidth()),
                    b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth())), "explicit API path parity");
        }
    }

    /** Captures one scripted CLI session.
     * @param project project directory
     * @param script newline-separated responses
     * @return console output
     */
    private static String runConsole(Path project, String script) {
        return ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner(script)) { new Main(scanner, project).run(); }
        });
    }

    /** Operation expected to report an I/O rejection. */
    @FunctionalInterface
    private interface IOOperation {
        /** Performs the operation.
         * @throws IOException if the operation rejects the path
         */
        void run() throws IOException;
    }

    /** Ensures an unsafe operation reports an I/O error.
     * @param action operation expected to fail
     */
    private static void rejects(IOOperation action) {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Unsafe path accepted");
    }

    /** Reports a failed path invariant.
     * @param condition tested condition
     * @param message failure diagnostic
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
