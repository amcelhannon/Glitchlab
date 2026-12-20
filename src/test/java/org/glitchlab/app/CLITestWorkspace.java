package org.glitchlab.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Scanner;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;

/** Isolates actual CLI exports from the project output directory and from other tests. */
final class CLITestWorkspace {
    /** Prevents instantiation of this test utility. */
    private CLITestWorkspace() { }

    /** Supplies isolated persistence for builder-only tests; Main's policy is tested separately.
     * @param scanner shared scripted answers
     * @return test persistence adapter
     */
    static AdvancedRecipeBuilder.RecipeFiles recipeFiles(Scanner scanner) {
        return new AdvancedRecipeBuilder.RecipeFiles() {
            /** {@inheritDoc} */
            @Override public Recipe load() throws IOException {
                return RecipeJsonCodec.decodeRecipe(Files.readString(Path.of(scanner.nextLine())));
            }
            /** {@inheritDoc} */
            @Override public void save(Recipe recipe) throws IOException {
                Files.writeString(Path.of(scanner.nextLine()), RecipeJsonCodec.encodeRecipe(recipe), java.nio.file.StandardOpenOption.CREATE_NEW);
            }
        };
    }

    /** Executes Main with an existing stale output, then moves the new output for inspection.
     * @param destination path for the finished test fixture
     * @param commands newline-separated user answers
     * @return captured console output
     * @throws IOException if the fixture cannot be created, moved or removed
     */
    static String runApplication(Path destination, String commands) throws IOException {
        Path root = Files.createTempDirectory(destination.getParent(), "cli-session-");
        try {
            Path output = Files.createDirectory(root.resolve("output"));
            Files.writeString(output.resolve("stale.txt"), "must be replaced without a prompt");
            Path input = Files.createDirectory(root.resolve("input"));
            // Existing fixtures use absolute paths. Stage actual input files inside the CLI root.
            var staged = new java.util.HashMap<Path, String>();
            var answers = new java.util.ArrayList<String>();
            for (String answer : commands.split("\\n", -1)) {
                Path candidate = null;
                try { candidate = Path.of(answer); } catch (java.nio.file.InvalidPathException ignored) { }
                if (candidate != null && candidate.isAbsolute() && Files.exists(candidate)) {
                    if (!staged.containsKey(candidate)) {
                        String name = "fixture-" + staged.size() + "-" + candidate.getFileName();
                        Path copy = input.resolve(name);
                        if (Files.isDirectory(candidate)) {
                            try (var paths = Files.walk(candidate)) {
                                for (Path entry : paths.toList()) Files.copy(entry, copy.resolve(candidate.relativize(entry)));
                            }
                        } else Files.copy(candidate, copy);
                        staged.put(candidate, name);
                    }
                    answers.add(staged.get(candidate));
                } else answers.add(answer);
            }
            String script = String.join("\n", answers);
            String captured = ConsoleTestOutput.capture(() -> {
                try (var scanner = new Scanner(script)) {
                    new Main(scanner, root).run();
                }
            });
            if (Files.exists(output.resolve("stale.txt"))) {
                throw new AssertionError("CLI did not replace the old output: " + captured);
            }
            Files.move(output, destination);
            return captured;
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
