package bl;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * Every agent diagnostic goes here instead of the console.
 *
 * <p>The game captures {@code System.out}/{@code System.err} into
 * {@code latest.log}, which is the first place anyone looks. This sink writes to
 * a dot-directory under the roaming profile and marks it hidden, so launcher
 * output never lands in the vanilla log files.</p>
 *
 * <p>Logging is best-effort: a failed write must never disturb the game.</p>
 */
public final class AgentLog {

    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private static volatile Path file;
    private static volatile boolean resolved;
    private static boolean fileHidden;

    private AgentLog() {
    }

    public static void info(String message) {
        write("INFO", message, null);
    }

    public static void warn(String message) {
        write("WARN", message, null);
    }

    public static void error(String message) {
        write("ERROR", message, null);
    }

    public static void error(String message, Throwable throwable) {
        write("ERROR", message, throwable);
    }

    public static void printStackTrace(Throwable throwable) {
        write("ERROR", "", throwable);
    }

    /** Where diagnostics currently go; null when the folder could not be created. */
    public static Path location() {
        return file();
    }

    private static synchronized void write(String level, String message, Throwable throwable) {
        try {
            Path target = file();
            if (target == null) {
                return;
            }
            StringBuilder line = new StringBuilder(192);
            line.append('[').append(LocalTime.now().format(TIME)).append("] [")
                    .append(level).append("] ");
            if (message != null) {
                line.append(message);
            }
            if (throwable != null) {
                StringWriter trace = new StringWriter();
                throwable.printStackTrace(new PrintWriter(trace));
                if (message != null && !message.isEmpty()) {
                    line.append(System.lineSeparator());
                }
                line.append(trace);
            }
            line.append(System.lineSeparator());
            Files.writeString(target, line.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!fileHidden) {
                // The file only exists after the first write, so it is hidden then.
                hide(target);
                fileHidden = true;
            }
        } catch (Throwable ignored) {
            // Diagnostics must never take the game down.
        }
    }

    private static Path file() {
        if (resolved) {
            return file;
        }
        resolved = true;
        try {
            Path directory = directory();
            Files.createDirectories(directory);
            hide(directory);
            Path target = directory.resolve("agent.log");
            if (Files.isRegularFile(target) && Files.size(target) > MAX_BYTES) {
                Path older = directory.resolve("agent.log.1");
                Files.deleteIfExists(older);
                Files.move(target, older);
            }
            // The first write creates the file; creating it here would throw
            // FileAlreadyExistsException on every later launch.
            hide(target);
            file = target;
        } catch (Throwable ignored) {
            file = null;
        }
        return file;
    }

    private static Path directory() {
        String appData = System.getenv("APPDATA");
        Path base = appData != null && !appData.isBlank()
                ? Path.of(appData)
                : Path.of(System.getProperty("user.home", "."));
        return base.resolve(".bald-agent").resolve("debug");
    }

    /** Hides the folder and file from Explorer on Windows; harmless elsewhere. */
    private static void hide(Path path) {
        try {
            Files.setAttribute(path, "dos:hidden", Boolean.TRUE);
        } catch (Throwable ignored) {
            // Not Windows, or this filesystem has no DOS attributes.
        }
    }
}
