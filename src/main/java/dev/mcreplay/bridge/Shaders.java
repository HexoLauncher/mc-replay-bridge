package dev.mcreplay.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * Shader packs through Iris, when it is installed. Everything goes through reflection
 * so the bridge still loads without Iris. Client thread only.
 *
 * <p>Shader packs draw their own fog, so vanilla fog settings do nothing under them.
 * Turning fog off sets the pack's fog options (BSL and the other Capt Tatsu packs) in
 * {@code shaderpacks/<pack>.txt}, the file the Iris options screen writes, and reloads.
 * The values the file had before are kept in {@code config/mc_replay_bridge_shader_fog.properties}
 * and put back when fog is turned on again.
 */
final class Shaders {
    /** Option values that remove distance and atmospheric fog. Unknown options are ignored by Iris. */
    private static final Map<String, String> NO_FOG = Map.of(
            "FAR_VANILLA_FOG", "0",
            "FOG_DENSITY", "0.00",
            "FOG_DENSITY_NETHER", "0.00",
            "FOG_DENSITY_END", "0.00");

    private static Boolean present;
    private static Class<?> irisClass;

    private Shaders() {}

    static boolean available() {
        if (present == null) {
            present = FabricLoader.getInstance().isModLoaded("iris");
            if (present) {
                for (String name : new String[]{"net.irisshaders.iris.Iris", "net.coderbot.iris.Iris"}) {
                    try {
                        irisClass = Class.forName(name);
                        break;
                    } catch (ClassNotFoundException ignored) {
                    }
                }
                if (irisClass == null) present = false;
            }
        }
        return present;
    }

    /** Shaders are switched on in the Iris config (a pack may still have failed to load). */
    static boolean enabled() {
        return available() && (boolean) call(apiConfig(), "areShadersEnabled");
    }

    /** A pack is actually rendering. */
    static boolean inUse() {
        return available() && (boolean) call(api(), "isShaderPackInUse");
    }

    static String packName() {
        if (!available()) return null;
        Object config = staticCall("getIrisConfig");
        Optional<?> name = (Optional<?>) call(config, "getShaderPackName");
        return name.map(Object::toString).orElse(null);
    }

    /** Packs in the shaderpacks folder (zips and folders). */
    static JsonArray packs() {
        JsonArray list = new JsonArray();
        if (!available()) return list;
        Path dir = (Path) staticCall("getShaderpacksDirectory");
        try (Stream<Path> files = Files.list(dir)) {
            files.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".zip") || Files.isDirectory(dir.resolve(name)))
                    .sorted()
                    .forEach(list::add);
        } catch (IOException ignored) {
        }
        return list;
    }

    /**
     * Turns shaders on or off. Picks the first pack in the folder when none is selected.
     * Returns true when this reloaded the renderer.
     */
    static boolean setEnabled(boolean enabled) {
        if (!available() || enabled() == enabled) return false;
        if (enabled && packName() == null && !packs().isEmpty()) {
            Object config = staticCall("getIrisConfig");
            call(config, "setShaderPackName", packs().get(0).getAsString());
        }
        // Compiles the pack's programs on this thread: a second or two.
        call(apiConfig(), "setShadersEnabledAndApply", enabled);
        BridgeMod.LOG.info("Shaders {} ({})", enabled ? "enabled" : "disabled", packName());
        return true;
    }

    static void validatePack(String name) {
        if (name == null) return;
        for (var pack : packs()) {
            if (name.equals(pack.getAsString())) return;
        }
        throw new IllegalArgumentException("unknown shader_pack: " + name);
    }

    static boolean applySettings(String name, Boolean fog, Boolean enabled) {
        if (selectPack(name, fog, enabled)) return true;
        // Fog options first, so switching shaders on loads them in the same reload.
        boolean reloaded = fog != null && setFog(fog) && inUse();
        if (enabled != null) reloaded |= setEnabled(enabled);
        return reloaded;
    }

    /** Apply a pack change and any accompanying options in one Iris reload. */
    private static boolean selectPack(String name, Boolean fog, Boolean enabled) {
        if (name == null) return false;
        String previous = packName();
        if (name.equals(previous)) return false;
        if (previous != null) migrateFogBackup(previous);
        Object config = staticCall("getIrisConfig");
        call(config, "setShaderPackName", name);
        if (fog != null) updateFogOptions(fog);
        if (enabled != null) call(config, "setShadersEnabled", enabled);
        call(config, "save");
        staticCall("reload");
        BridgeMod.LOG.info("Selected shader pack {}", name);
        return true;
    }

    /** True when the pack's options file currently removes fog. */
    static boolean fogRemoved() {
        Path options = optionsFile();
        if (options == null) return false;
        Properties values = read(options);
        return NO_FOG.entrySet().stream().allMatch(e -> e.getValue().equals(values.getProperty(e.getKey())));
    }

    /**
     * Writes the pack's fog options and reloads the pack when it is in use. Returns true
     * when the options changed.
     */
    static boolean setFog(boolean fog) {
        if (!updateFogOptions(fog)) return false;
        if (inUse()) {
            try {
                staticCall("reload");
            } catch (RuntimeException e) {
                BridgeMod.LOG.warn("Iris could not reload the shader pack", e);
            }
        }
        return true;
    }

    private static boolean updateFogOptions(boolean fog) {
        Path options = optionsFile();
        if (options == null || fogRemoved() == !fog) return false;
        Properties values = read(options);
        String pack = packName();
        Properties backup = migrateFogBackup(pack);
        for (String key : NO_FOG.keySet()) {
            String backupKey = pack + "/" + key;
            if (fog) {
                String original = (String) backup.remove(backupKey);
                if (original == null) values.remove(key);
                else values.setProperty(key, original);
            } else {
                String original = values.getProperty(key);
                if (original != null) backup.setProperty(backupKey, original);
                else backup.remove(backupKey);
                values.setProperty(key, NO_FOG.get(key));
            }
        }
        if (!fog || Files.exists(fogBackupFile())) write(fogBackupFile(), backup);
        write(options, values);
        BridgeMod.LOG.info("Shader fog {}", fog ? "restored" : "removed");
        return true;
    }

    private static Path fogBackupFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("mc_replay_bridge_shader_fog.properties");
    }

    /** Old bridge versions stored one backup, for the currently selected pack. */
    private static Properties migrateFogBackup(String pack) {
        Path saved = fogBackupFile();
        Properties backup = read(saved);
        boolean changed = false;
        for (String key : NO_FOG.keySet()) {
            String original = (String) backup.remove(key);
            if (original != null) {
                backup.setProperty(pack + "/" + key, original);
                changed = true;
            }
        }
        if (changed) write(saved, backup);
        return backup;
    }

    static JsonObject status() {
        JsonObject json = new JsonObject();
        json.addProperty("available", available());
        if (!available()) return json;
        json.addProperty("pack_selection", true);
        json.addProperty("enabled", enabled());
        json.addProperty("in_use", inUse());
        json.addProperty("pack", packName());
        json.addProperty("fog_removed", fogRemoved());
        json.add("packs", packs());
        return json;
    }

    // ------------------------------------------------------------------ helpers

    private static Path optionsFile() {
        String pack = packName();
        if (pack == null) return null;
        return ((Path) staticCall("getShaderpacksDirectory")).resolve(pack + ".txt");
    }

    private static Properties read(Path file) {
        Properties values = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
                values.load(in);
            } catch (IOException e) {
                BridgeMod.LOG.warn("Could not read {}", file, e);
            }
        }
        return values;
    }

    private static void write(Path file, Properties values) {
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.ISO_8859_1)) {
            values.store(out, null);
        } catch (IOException e) {
            throw new IllegalStateException("could not write " + file + ": " + e, e);
        }
    }

    private static Object api() {
        try {
            return Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getInstance").invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Iris API unavailable", e);
        }
    }

    private static Object apiConfig() {
        return call(api(), "getConfig");
    }

    private static Object staticCall(String name) {
        try {
            return irisClass.getMethod(name).invoke(null);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException("Iris." + name + " failed: " + cause, cause);
        }
    }

    private static Object call(Object target, String name, Object... args) {
        try {
            for (Method method : target.getClass().getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == args.length) {
                    method.setAccessible(true);
                    return method.invoke(target, args);
                }
            }
            throw new NoSuchMethodException(target.getClass().getName() + "." + name);
        } catch (ReflectiveOperationException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException("Iris " + name + " failed: " + cause, cause);
        }
    }
}
