package dev.mcreplay.bridge;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Starts the localhost control server; everything else runs on demand. */
public final class BridgeMod implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("mc_replay_bridge");
    private static final class ConfigHolder {
        private static final Config CONFIG = loadConfig();
    }

    /**
     * {@code config/mc_replay_bridge.properties}: {@code port}, {@code hidden}.
     * Environment {@code MCREPLAY_BRIDGE_PORT} / {@code MCREPLAY_BRIDGE_HIDDEN=1} override it,
     * so a launcher can set them per launch.
     */
    record Config(int port, boolean hidden) {}

    @Override
    public void onInitializeClient() {
        new BridgeServer(ConfigHolder.CONFIG.port()).start();
    }

    public static boolean hidden() {
        return ConfigHolder.CONFIG.hidden();
    }

    private static Config loadConfig() {
        Properties properties = new Properties();
        Path file = FabricLoader.getInstance().getConfigDir().resolve("mc_replay_bridge.properties");
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            } catch (IOException e) {
                LOG.warn("Could not read {}", file, e);
            }
        }
        String port = firstNonBlank(System.getenv("MCREPLAY_BRIDGE_PORT"), properties.getProperty("port"), "7879");
        String hidden = firstNonBlank(System.getenv("MCREPLAY_BRIDGE_HIDDEN"), properties.getProperty("hidden"), "false");
        return new Config(Integer.parseInt(port.trim()), hidden.trim().equals("1") || hidden.trim().equalsIgnoreCase("true"));
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.isBlank()) return value;
        return "";
    }
}
