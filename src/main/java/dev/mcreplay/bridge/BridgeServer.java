package dev.mcreplay.bridge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Minimal HTTP/1.1 server bound to 127.0.0.1. Mojang's bundled Java runtime may
 * omit the jdk.httpserver module, so this stays on plain sockets.
 *
 * <ul>
 *   <li>{@code GET /status}</li>
 *   <li>{@code POST /open {"path": ".mcpr or Flashback .zip", "quick": true}} (Replay Mod quick-seek mode is the default)</li>
 *   <li>{@code POST /quick {"enabled": true}} switches Replay Mod's indexed quick-seek mode (no-op with Flashback)</li>
 *   <li>{@code POST /frame {"replay_ms", "position":[x,y,z], "forward":[x,y,z], "roll_deg", "fov_deg", "width", "height"}}
 *       returns {@code image/bmp}; timings are in {@code X-Bridge-*} headers. Optional
 *       {@code "render_distance"} (chunks), {@code "fog"} (false removes terrain fog, also a shader pack's) and
 *       {@code "shaders"} (Iris shader pack on or off) and {@code "shader_pack"} (a name from
 *       status) persist. An unknown shader pack returns 400.</li>
 *   <li>{@code GET /palette} block-state colour table for the editor's terrain map ({@link BlockPalette}).</li>
 * </ul>
 */
final class BridgeServer {
    private static final Gson GSON = new Gson();
    private static final Gson WITH_NULLS = new GsonBuilder().serializeNulls().create();
    private final ReentrantReadWriteLock exportGate = new ReentrantReadWriteLock();
    private final int port;

    BridgeServer(int port) {
        this.port = port;
    }

    void start() {
        Thread acceptor = new Thread(() -> {
            try (ServerSocket server = new ServerSocket(port, 16, InetAddress.getLoopbackAddress())) {
                BridgeMod.LOG.info("MC Replay bridge listening on 127.0.0.1:{}", port);
                while (true) {
                    Socket socket = server.accept();
                    Thread worker = new Thread(() -> serve(socket), "mc-replay-bridge-request");
                    worker.setDaemon(true);
                    worker.start();
                }
            } catch (IOException e) {
                BridgeMod.LOG.error("MC Replay bridge server stopped", e);
            }
        }, "mc-replay-bridge-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    private void serve(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";
            int length = 0;
            String header;
            while ((header = readLine(in)) != null && !header.isEmpty()) {
                int colon = header.indexOf(':');
                if (colon > 0 && header.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals("content-length")) {
                    length = Integer.parseInt(header.substring(colon + 1).trim());
                }
            }
            byte[] body = in.readNBytes(length);
            Response response;
            try {
                response = route(method, path, new String(body, StandardCharsets.UTF_8));
            } catch (Bridge.Busy e) {
                JsonObject error = new JsonObject();
                error.addProperty("ok", false);
                error.addProperty("busy", true);
                error.addProperty("error", e.getMessage());
                response = Response.json(503, error);
            } catch (Exception e) {
                JsonObject error = new JsonObject();
                error.addProperty("ok", false);
                error.addProperty("error", String.valueOf(e.getMessage() == null ? e : e.getMessage()));
                response = Response.json(500, error);
            }
            write(out, response);
        } catch (IOException ignored) {
            // Client went away.
        }
    }

    private Response route(String method, String path, String body) throws Exception {
        if (method.equals("OPTIONS")) return new Response(204, "text/plain", new byte[0], new LinkedHashMap<>());
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        switch (method + " " + path) {
            case "GET /export": return Response.json(200, Export.status(), WITH_NULLS);
            case "POST /export/cancel":
                Export.cancel();
                return ok(200);
            case "POST /export":
                if (!exportGate.writeLock().tryLock()) return requestError(409, "a replay operation is in progress");
                try {
                    if (Export.running()) return requestError(409, "an export is in progress");
                    Export.start(Export.Request.parse(GSON.fromJson(body, JsonObject.class)));
                    return ok(202);
                } catch (JsonParseException | IllegalArgumentException e) {
                    return requestError(400, e.getMessage());
                } finally {
                    exportGate.writeLock().unlock();
                }
            case "POST /frame", "POST /open", "POST /close", "POST /quick", "POST /mask":
                if (!exportGate.readLock().tryLock()) return requestError(409, "an export is in progress");
                try {
                    if (Export.running()) return requestError(409, "an export is in progress");
                    if (path.equals("/close")) return Response.json(200, Bridge.close());
                    return routeReplay(method, path, body);
                } finally {
                    exportGate.readLock().unlock();
                }
            default: return routeReplay(method, path, body);
        }
    }

    private Response routeReplay(String method, String path, String body) throws Exception {
        if (path.equals("/mask")) {
            if (method.equals("GET")) return Response.json(200, Mask.status(), WITH_NULLS);
            if (method.equals("POST")) {
                try {
                    return Response.json(200, Mask.apply(GSON.fromJson(body, JsonObject.class)));
                } catch (JsonParseException | IllegalArgumentException e) {
                    return requestError(400, e.getMessage());
                }
            }
        }
        JsonObject request = body.isBlank() ? new JsonObject() : GSON.fromJson(body, JsonObject.class);
        return switch (method + " " + path) {
            case "GET /status" -> {
                JsonObject status = Bridge.status();
                status.addProperty("export", true);
                yield Response.json(200, status);
            }
            case "GET /editor-state" -> Response.json(200, Bridge.editorState());
            case "GET /palette" -> new Response(200, "application/octet-stream", BlockPalette.export(), new LinkedHashMap<>());
            case "POST /open" -> Response.json(200, Bridge.open(request.get("path").getAsString(),
                    !request.has("quick") || request.get("quick").getAsBoolean()));
            case "POST /quick" -> Response.json(200, Bridge.quickMode(!request.has("enabled") || request.get("enabled").getAsBoolean()));
            case "POST /frame" -> {
                long started = System.nanoTime();
                Bridge.Frame frame;
                try {
                    frame = Bridge.frame(FrameRequest.parse(request));
                } catch (IllegalArgumentException e) {
                    yield requestError(400, e.getMessage());
                }
                long encodeStarted = System.nanoTime();
                byte[] bmp = Bmp.encode(frame);
                double encodeMs = (System.nanoTime() - encodeStarted) / 1e6;
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("X-Bridge-Readback-Ms", String.format(Locale.ROOT, "%.2f", frame.readbackMs()));
                headers.put("X-Bridge-Scale-Ms", String.format(Locale.ROOT, "%.2f", frame.scaleMs()));
                headers.put("X-Bridge-Encode-Ms", String.format(Locale.ROOT, "%.2f", encodeMs));
                // Dispatch + capture + scale + encode, excluding socket transmission.
                headers.put("X-Bridge-Http-Ms", String.format(Locale.ROOT, "%.2f", (System.nanoTime() - started) / 1e6));
                headers.put("X-Bridge-Replay-Ms", Integer.toString(frame.replayMs()));
                headers.put("X-Bridge-Jump-Ms", String.format(Locale.ROOT, "%.2f", frame.jumpMs()));
                headers.put("X-Bridge-Wait-Frames", Integer.toString(frame.waitedFrames()));
                headers.put("X-Bridge-Total-Ms", String.format(Locale.ROOT, "%.2f", frame.totalMs()));
                headers.put("X-Bridge-Terrain-Complete", Boolean.toString(frame.terrainComplete()));
                headers.put("X-Bridge-Size", frame.width() + "x" + frame.height());
                if (frame.depth() != null) {
                    headers.put("X-Bridge-Depth", frame.depth().status());
                    headers.put("X-Bridge-Depth-Ms", String.format(Locale.ROOT, "%.2f", frame.depth().ms()));
                    if (frame.depth().values() != null)
                        yield new Response(200, "application/x-mcreplay-frame", frame.depth().container(bmp), headers);
                }
                yield new Response(200, "image/bmp", bmp, headers);
            }
            default -> {
                JsonObject error = new JsonObject();
                error.addProperty("ok", false);
                error.addProperty("error", "unknown endpoint " + method + " " + path);
                yield Response.json(404, error);
            }
        };
    }

    private static Response requestError(int status, String message) {
        JsonObject error = new JsonObject();
        error.addProperty("ok", false);
        error.addProperty("error", message);
        return Response.json(status, error);
    }

    private static Response ok(int status) {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        return Response.json(status, json);
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') line.write(b);
        }
        if (b == -1 && line.size() == 0) return null;
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    private static void write(OutputStream out, Response response) throws IOException {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(response.status).append(response.status < 300 ? " OK" : " Error").append("\r\n");
        head.append("Content-Type: ").append(response.contentType).append("\r\n");
        head.append("Content-Length: ").append(response.body.length).append("\r\n");
        head.append("Access-Control-Allow-Origin: *\r\n");
        head.append("Access-Control-Allow-Headers: Content-Type\r\n");
        head.append("Access-Control-Expose-Headers: *\r\n");
        head.append("Cache-Control: no-store\r\n");
        head.append("Connection: close\r\n");
        response.headers.forEach((k, v) -> head.append(k).append(": ").append(v).append("\r\n"));
        head.append("\r\n");
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(response.body);
        out.flush();
    }

    private record Response(int status, String contentType, byte[] body, Map<String, String> headers) {
        static Response json(int status, JsonObject value) {
            return json(status, value, GSON);
        }

        static Response json(int status, JsonObject value, Gson gson) {
            return new Response(status, "application/json; charset=utf-8",
                    gson.toJson(value).getBytes(StandardCharsets.UTF_8), new LinkedHashMap<>());
        }
    }
}
