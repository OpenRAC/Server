package com.openrac.common.utils.logger;

import com.openrac.common.system.constants.LogConstants;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Finds out whether the output understands ANSI colours. A Windows console does so only after a
 * program asks for it, and prints the codes as text until then.
 */

final class ConsoleColours {
    static final boolean enabled = isSupported(System.getProperty("os.name"), LogConstants.TERMINAL);

    /** Nothing to construct. */

    private ConsoleColours() {}

    /**
     * @param system The operating system's name.
     * @param terminal The terminal's name, or null when none is set.
     * @return Whether to colour the output.
     */

    static boolean isSupported(String system, String terminal) {
        // Only Windows has consoles that print the codes.
        if (!system.startsWith("Windows")) return true;

        try {
            return enableWindowsColours(terminal);
        } catch (Throwable unavailable) {
            // Plain text is readable everywhere.
            return false;
        }
    }

    /**
     * Asks the Windows console to read ANSI codes.
     * @param terminal The terminal's name, or null when none is set.
     * @return Whether the output understands them now.
     * @throws Throwable If Windows cannot be called.
     */

    private static boolean enableWindowsColours(String terminal) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32", arena);
            MethodHandle getHandle = linker.downcallHandle(kernel.findOrThrow("GetStdHandle"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            MethodHandle getMode = linker.downcallHandle(kernel.findOrThrow("GetConsoleMode"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle setMode = linker.downcallHandle(kernel.findOrThrow("SetConsoleMode"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

            MemorySegment output = (MemorySegment) getHandle.invokeExact(LogConstants.WINDOWS_OUTPUT);
            MemorySegment mode = arena.allocate(ValueLayout.JAVA_INT);

            // Files and pipes have no mode. Git Bash names its terminal.
            if ((int) getMode.invokeExact(output, mode) == 0) return terminal != null;

            return (int) setMode.invokeExact(output, mode.get(ValueLayout.JAVA_INT, 0) | LogConstants.WINDOWS_ANSI_MODE) != 0;
        }
    }
}
