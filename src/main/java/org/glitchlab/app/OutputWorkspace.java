package org.glitchlab.app;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.regex.Pattern;
import java.util.List;

/** Resolves CLI paths and protects explicit output replacement targets. */
final class OutputWorkspace {
    /** Recognizes machine paths left in third-party diagnostics after the project prefix is removed. */
    private static final Pattern ABSOLUTE_PATH = Pattern.compile(
            "(?i)[a-z]:[/\\\\]|(?<![\\w./\\\\-])[/\\\\]\\S");

    /** Prevents instantiation of the stateless output boundary. */
    private OutputWorkspace() { }

    /**
     * Creates a destination, replaces a confirmed directory, or creates a new child
     * without deleting existing content. The current working directory, its ancestors and selected input files
     * are never replacement targets. No output ownership markers or history are saved.
     * @param requested desired output directory
     * @param replace true when the caller has authorized replacement (explicit API consent or fixed CLI policy)
     * @param inputs selected media and recipe paths that must not be deleted
     * @return directory available for export
     * @throws IOException if the destination cannot safely be created
     */
    static Path prepareOutputDirectory(Path requested, boolean replace, List<Path> inputs) throws IOException {
        Path root = requested.toAbsolutePath().normalize();
        if (root.getParent() == null) throw new IllegalArgumentException("Choose a dedicated output directory");
        // Resolve existing ancestors before creating anything; a symlink in a
        // parent path must not bypass the protection of input or project trees.
        if (Files.isSymbolicLink(root)) throw new IOException("Output cannot be a symbolic link");
        root = resolveDestination(root);
        Path project = Path.of("").toRealPath();
        if (project.startsWith(root)) {
            throw new IllegalArgumentException("Choose a dedicated output directory, not the project root or its parent");
        }
        if (Files.isSymbolicLink(root) || (Files.exists(root) && !Files.isDirectory(root))) {
            throw new IOException("Output must be a directory, not a file or symbolic link");
        }
        for (Path input : inputs) {
            Path realInput = input.toRealPath();
            if (realInput.startsWith(root) || root.startsWith(realInput)) {
                throw new IOException("Output overlaps an input path: " + input);
            }
        }
        if (Files.exists(root)) {
            if (!replace) return Files.createTempDirectory(root, "render-");
            // Validate the entire replacement tree before deleting any entry.
            // A directory junction may be reported as a directory on Windows.
            var entries = new ArrayList<Path>();
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                /** {@inheritDoc} */
                @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                        throws IOException {
                    if (!directory.toRealPath().equals(directory)) {
                        throw new IOException("Cannot replace a directory containing a linked directory");
                    }
                    checkReplacementEntry(directory);
                    entries.add(directory);
                    return FileVisitResult.CONTINUE;
                }

                /** {@inheritDoc} */
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                        throws IOException {
                    checkReplacementEntry(file);
                    entries.add(file);
                    return FileVisitResult.CONTINUE;
                }
            });
            for (Path path : entries.stream().sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
        return Files.createDirectories(root);
    }
    /** Rejects nested projects before output replacement.
     * @param path directory or file within the replacement target
     * @throws IOException if a project marker is present
     */
    private static void checkReplacementEntry(Path path) throws IOException {
        String name = path.getFileName().toString();
        if (name.equals("pom.xml") || name.equals(".git")) {
            throw new IOException("Cannot replace a directory containing a project");
        }
    }

    /**
     * Identifies the CLI project from a supported build location. The fallback
     * is the launch directory itself; no search of parent or sibling directories
     * is performed.
     * @param codeLocation location of Main's compiled classes or application JAR
     * @param workingDirectory JVM launch directory
     * @return real directory containing the project POM and input folder
     * @throws IOException if the project cannot be located
     */
    static Path locateCLIProjectDirectory(Path codeLocation, Path workingDirectory) throws IOException {
        Path location = codeLocation.toAbsolutePath().normalize();
        Path parent = location.getParent();
        Path project = workingDirectory;
        if (parent != null && parent.getParent() != null) {
            String name = location.getFileName().toString();
            if (parent.endsWith("target") && (name.equals("classes") || name.equals("glitch-lab.jar"))) {
                project = parent.getParent();
            } else if (parent.endsWith(Path.of("out", "production"))
                    && parent.getParent().getParent() != null) {
                // IntelliJ's default non-Maven production compiler output.
                project = parent.getParent().getParent();
            }
        }
        project = project.toRealPath();
        if (!Files.isRegularFile(project.resolve("pom.xml"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Open the Glitch Lab project containing pom.xml and input/");
        }
        resolveCLIInputDirectory(project);
        return project;
    }

    /** Validates that input/ is an actual directory inside the project.
     * @param project real project root
     * @return real input directory
     * @throws IOException if the directory is missing or linked elsewhere
     */
    private static Path resolveCLIInputDirectory(Path project) throws IOException {
        Path input = project.resolve("input");
        if (!Files.isDirectory(input, LinkOption.NOFOLLOW_LINKS)
                || !input.toRealPath().equals(input)) {
            throw new IOException("input/ must be a directory inside the Glitch Lab project");
        }
        return input;
    }

    /** Resolves an input-relative name, rejecting absolute paths and directory escape.
     * @param projectDirectory CLI project root
     * @param name user-supplied file or directory name relative to input/
     * @return validated local path used internally by the shared media loaders
     * @throws IOException if the entry is missing, linked or outside input/
     */
    static Path resolveInputPath(Path projectDirectory, String name) throws IOException {
        Path path;
        try {
            // Accept portable separators as well as Windows separators.
            path = Path.of(name.replace('\\', '/'));
        } catch (InvalidPathException invalid) {
            throw new IOException("Enter a valid filename relative to input/");
        }
        if (path.getRoot() != null || name.matches("(?i)^[a-z]:.*")) {
            throw new IOException("Enter a relative path inside input/");
        }
        Path input = resolveCLIInputDirectory(projectDirectory.toRealPath());
        Path candidate = input.resolve(path).normalize();
        if (!candidate.startsWith(input)) throw new IOException("Path must remain inside input/");
        // Check only the requested components, before following any links. Real
        // path checks also catch directory junctions that are not symbolic links.
        Path checked = input;
        for (Path component : input.relativize(candidate)) {
            checked = checked.resolve(component);
            if (Files.isSymbolicLink(checked)) throw new IOException("Symbolic links are not accepted inside input/");
            if (!Files.exists(checked, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("File or directory not found: " + displayCLIPath(input.getParent(), candidate));
            }
            Path real = checked.toRealPath();
            if (!real.startsWith(input)) throw new IOException("Path must remain inside input/");
        }
        return candidate;
    }

    /** Automatically replaces only the dedicated CLI output directory.
     * @param projectDirectory CLI project root
     * @param inputs selected paths that must survive replacement
     * @return ready output directory
     * @throws IOException if output aliases protected input or is unsafe
     */
    static Path prepareCLIOutputDirectory(Path projectDirectory, List<Path> inputs) throws IOException {
        Path project = projectDirectory.toRealPath();
        resolveCLIInputDirectory(project);
        Path output = project.resolve("output");
        if (Files.isSymbolicLink(output) || (Files.exists(output, LinkOption.NOFOLLOW_LINKS)
                && !output.toRealPath().equals(output))) {
            throw new IOException("output/ must be a directory inside the Glitch Lab project");
        }
        return prepareOutputDirectory(output, true, inputs);
    }

    /** Expresses a validated project path using portable relative separators.
     * @param projectDirectory CLI project root
     * @param path path within the project
     * @return project-relative display name
     */
    static String displayCLIPath(Path projectDirectory, Path path) {
        return projectDirectory.relativize(path).toString().replace('\\', '/');
    }

    /** Removes the machine-specific project prefix from shared-loader diagnostics.
     * Unmapped paths in operating-system or external-tool messages are suppressed.
     * @param projectDirectory CLI project root
     * @param failure reported operation failure
     * @return diagnostic suitable for the interactive console
     */
    static String describeCLIError(Path projectDirectory, Throwable failure) {
        String message = failure.getMessage();
        if (message != null) {
            String prefix = projectDirectory.toString();
            message = message.replace(prefix + projectDirectory.getFileSystem().getSeparator(), "")
                    .replace(prefix.replace('\\', '/') + "/", "");
            if (!ABSOLUTE_PATH.matcher(message).find()) return message;
        }
        return "File or media operation failed. Check input/, output/ and any required video tools.";
    }

    /**
     * Resolves the real location of an existing ancestor and appends nonexistent
     * descendants without creating them before validation.
     * @param path absolute normalized destination
     * @return destination with existing symlink ancestors resolved
     * @throws IOException if the existing ancestor cannot be resolved
     */
    private static Path resolveDestination(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return path.toRealPath();
        return resolveDestination(path.getParent()).resolve(path.getFileName());
    }
}
