package net.kztmc.sodiumrust.bridge;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

public final class NativeLibraryLoader {
    private static final String RESOURCE =
            "/natives/windows-x86_64/sodium_rust.dll";

    private NativeLibraryLoader() {
    }

    public static void load() throws IOException {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        if (!os.contains("windows")) {
            throw new UnsupportedOperationException("Only Windows is supported by this MVP.");
        }
        if (!arch.equals("amd64") && !arch.equals("x86_64")) {
            throw new UnsupportedOperationException("Only Windows x64 is supported by this MVP.");
        }

        Path nativeDirectory = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("sodium-rust")
                .resolve("native")
                .resolve("0.1.0");

        Files.createDirectories(nativeDirectory);
        Path libraryPath = nativeDirectory.resolve("sodium_rust.dll");

        try (InputStream input = NativeLibraryLoader.class.getResourceAsStream(RESOURCE)) {
            if (input == null) {
                throw new IOException("Native library resource is missing: " + RESOURCE);
            }
            Files.copy(input, libraryPath, StandardCopyOption.REPLACE_EXISTING);
        }

        System.load(libraryPath.toAbsolutePath().toString());
    }
}
