package com.magpie.android;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 本机 MCP 技能服务（Streamable HTTP）：把资源库 library/skills 里的技能
 * 按需提供给支持 MCP 的 Agent。
 *
 * <p>默认只监听 127.0.0.1；开启「允许局域网访问」时监听 0.0.0.0。只读技能目录，
 * 不向模型请求注入任何内容。
 * Agent 自己决定何时调 {@code Magpie_skill_list} / {@code Magpie_skill_get} /
 * {@code Magpie_skill_file}。
 */
final class SkillMcp {

    private static final String TAG = "MagpieSkillMcp";
    static final int DEFAULT_PORT = 3427;
    private static final int MAX_BODY = 1024 * 1024;
    private static final int MAX_SKILL_MD = 200 * 1024;
    private static final int MAX_SKILL_FILE = 300 * 1024;
    private static final int MAX_DESC = 400;
    private static final int MAX_FILES = 120;

    private static ServerSocket server;
    private static Thread acceptThread;
    private static volatile boolean running;
    private static volatile int port;
    private static volatile String lastError = "";
    private static volatile String token = "";
    private static volatile Context appCtx;
    private static volatile boolean lanBound;

    private SkillMcp() {
    }

    // ------------------------------------------------------------------
    // 服务生命周期
    // ------------------------------------------------------------------

    /** 按当前设置启动或停止；App 启动与开关切换时调用。 */
    static synchronized void sync(Context ctx) {
        if (ctx == null) {
            return;
        }
        appCtx = ctx.getApplicationContext();
        if (Prefs.skillMcpEnabled(ctx)) {
            startLocked(appCtx);
        } else {
            stopLocked();
        }
    }

    static synchronized boolean start(Context ctx) {
        if (ctx != null) {
            appCtx = ctx.getApplicationContext();
        }
        return appCtx != null && startLocked(appCtx);
    }

    static synchronized void stop() {
        stopLocked();
    }

    static boolean isRunning() {
        return running;
    }

    static int runningPort() {
        return running ? port : 0;
    }

    static String lastError() {
        return lastError == null ? "" : lastError;
    }

    private static boolean startLocked(Context ctx) {
        boolean wantLan = Prefs.lan(ctx);
        if (running && server != null && !server.isClosed() && lanBound == wantLan) {
            return true;
        }
        if (running) {
            // 允许局域网访问开关变了：按新的监听地址重开
            stopLocked();
        }
        lastError = "";
        token = Prefs.skillMcpToken(ctx);
        String bindHost = wantLan ? "0.0.0.0" : "127.0.0.1";
        for (int p = DEFAULT_PORT; p < DEFAULT_PORT + 8; p++) {
            try {
                ServerSocket ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(InetAddress.getByName(bindHost), p), 16);
                server = ss;
                port = p;
                running = true;
                lanBound = wantLan;
                final ServerSocket listening = ss;
                final String tk = token;
                acceptThread = new Thread(() -> acceptLoop(listening, tk), "Magpie-skillmcp");
                acceptThread.setDaemon(true);
                acceptThread.start();
                Log.i(TAG, "skill MCP listening on " + bindHost + ":" + p);
                return true;
            } catch (IOException e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            }
        }
        running = false;
        server = null;
        port = 0;
        Log.w(TAG, "skill MCP start failed: " + lastError);
        return false;
    }

    private static void stopLocked() {
        running = false;
        lanBound = false;
        ServerSocket s = server;
        server = null;
        port = 0;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        Thread t = acceptThread;
        acceptThread = null;
        if (t != null) {
            t.interrupt();
        }
    }

    /** 给设置面板显示的完整 MCP URL（带服务 token）。 */
    static String url(Context ctx) {
        return urlFor(ctx, "127.0.0.1");
    }

    /** 指定主机名的 MCP URL（局域网设备用实际 Wi-Fi IP）。 */
    static String urlFor(Context ctx, String host) {
        int p = runningPort() > 0 ? runningPort() : DEFAULT_PORT;
        return "http://" + host + ":" + p + "/mcp/" + Prefs.skillMcpToken(ctx);
    }

    static int skillCount(Context ctx) {
        File root = skillsRoot(ctx);
        File[] kids = root == null ? null : root.listFiles();
        if (kids == null) {
            return 0;
        }
        int n = 0;
        for (File k : kids) {
            if (k.isDirectory() && new File(k, "SKILL.md").isFile()) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------
    // HTTP / MCP 传输
    // ------------------------------------------------------------------

    private static void acceptLoop(ServerSocket ss, String tk) {
        while (running && !ss.isClosed()) {
            try {
                Socket c = ss.accept();
                Thread t = new Thread(() -> serve(c, tk), "Magpie-skillmcp-io");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "accept: " + e.getMessage());
                }
            }
        }
    }

    private static void serve(Socket c, String tk) {
        try {
            c.setSoTimeout(20000);
            InputStream in = c.getInputStream();
            OutputStream out = c.getOutputStream();
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                respond(out, 400, "Bad Request", "text/plain; charset=utf-8", "bad request");
                return;
            }
            String method = parts[0];
            String target = parts[1];
            // headers
            long contentLength = -1;
            String auth = "";
            String origin = "";
            int headerBytes = 0;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                headerBytes += line.length() + 2;
                if (headerBytes > 32768) {
                    respond(out, 400, "Bad Request", "text/plain; charset=utf-8", "header too large");
                    return;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if ("content-length".equals(name)) {
                    try {
                        contentLength = Long.parseLong(value);
                    } catch (Exception ignored) {
                        contentLength = -1;
                    }
                } else if ("authorization".equals(name)) {
                    auth = value;
                } else if ("origin".equals(name)) {
                    origin = value;
                }
            }

            // DNS rebinding 防护：只接受没有 Origin 或本机 Origin 的请求
            if (!origin.isEmpty() && !isLocalOrigin(origin)) {
                respond(out, 403, "Forbidden", "application/json; charset=utf-8",
                        "{\"error\":\"origin not allowed\"}");
                return;
            }

            String path = target;
            if (path.startsWith("http://") || path.startsWith("https://")) {
                int scheme = path.indexOf("://") + 3;
                int slash = path.indexOf('/', scheme);
                path = slash < 0 ? "/" : path.substring(slash);
            }
            String query = "";
            int qi = path.indexOf('?');
            if (qi >= 0) {
                query = path.substring(qi + 1);
                path = path.substring(0, qi);
            }
            while (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }

            if (!authorized(path, query, auth, tk)) {
                respond(out, 403, "Forbidden", "application/json; charset=utf-8",
                        "{\"error\":\"bad or missing token\"}");
                return;
            }

            if ("OPTIONS".equalsIgnoreCase(method)) {
                respond(out, 204, "No Content", "", "", "Allow: POST, GET, DELETE, OPTIONS\r\n");
                return;
            }
            if ("DELETE".equalsIgnoreCase(method)) {
                respond(out, 200, "OK", "application/json; charset=utf-8", "{}");
                return;
            }
            if ("GET".equalsIgnoreCase(method)) {
                // 无状态服务不提供独立 SSE 流；Streamable HTTP 允许用 405 告知客户端走 POST。
                respond(out, 405, "Method Not Allowed", "application/json; charset=utf-8",
                        "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32000,\"message\":\"Use POST for MCP\"},\"id\":null}",
                        "Allow: POST, OPTIONS, DELETE\r\n");
                return;
            }
            if (!"POST".equalsIgnoreCase(method)) {
                respond(out, 405, "Method Not Allowed", "text/plain; charset=utf-8",
                        "method not allowed", "Allow: POST, OPTIONS, DELETE\r\n");
                return;
            }
            if (contentLength < 0 || contentLength > MAX_BODY) {
                respond(out, contentLength > MAX_BODY ? 413 : 411,
                        contentLength > MAX_BODY ? "Payload Too Large" : "Length Required",
                        "application/json; charset=utf-8", "{\"error\":\"body length\"}");
                return;
            }
            byte[] raw = readFully(in, (int) contentLength);
            if (raw == null) {
                respond(out, 400, "Bad Request", "text/plain; charset=utf-8", "bad body");
                return;
            }
            String body = new String(raw, StandardCharsets.UTF_8);
            String resp = handleJsonRpc(body);
            if (resp == null) {
                // notification: no JSON-RPC response body
                respond(out, 202, "Accepted", "", "");
                return;
            }
            respond(out, 200, "OK", "application/json; charset=utf-8", resp);
        } catch (Throwable t) {
            Log.w(TAG, "serve: " + t);
        } finally {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean isLocalOrigin(String origin) {
        String o = origin.toLowerCase(Locale.ROOT);
        return o.startsWith("http://127.0.0.1") || o.startsWith("http://localhost")
                || o.startsWith("https://127.0.0.1") || o.startsWith("https://localhost");
    }

    private static boolean authorized(String path, String query, String auth, String tk) {
        if (tk == null || tk.isEmpty()) {
            return false;
        }
        if (path.equals("/mcp/" + tk) || path.equals("/mcp")) {
            if (path.equals("/mcp/" + tk)) {
                return true;
            }
            if (auth != null && auth.toLowerCase(Locale.ROOT).startsWith("bearer ")
                    && tk.equals(auth.substring(7).trim())) {
                return true;
            }
            for (String kv : query.split("&")) {
                int eq = kv.indexOf('=');
                if (eq > 0 && "key".equals(kv.substring(0, eq))
                        && tk.equals(kv.substring(eq + 1))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) >= 0) {
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                buf.write(b);
            }
            if (buf.size() > 16384) {
                throw new IOException("line too long");
            }
        }
        if (b < 0 && buf.size() == 0) {
            return null;
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(out, got, n - got);
            if (r < 0) {
                return null;
            }
            got += r;
        }
        return out;
    }

    private static void respond(OutputStream out, int code, String reason, String type,
                                String body, String extraHeaders) throws IOException {
        byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        if (type != null && !type.isEmpty() && b.length > 0) {
            h.append("Content-Type: ").append(type).append("\r\n");
        }
        if (extraHeaders != null) {
            h.append(extraHeaders);
        }
        h.append("Content-Length: ").append(b.length).append("\r\n");
        h.append("Cache-Control: no-store\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        if (b.length > 0) {
            out.write(b);
        }
        out.flush();
    }

    private static void respond(OutputStream out, int code, String reason, String type,
                                String body) throws IOException {
        respond(out, code, reason, type, body, "");
    }

    // ------------------------------------------------------------------
    // JSON-RPC / MCP
    // ------------------------------------------------------------------

    /** 返回要写回的 JSON；null 表示全是通知，只回 202。 */
    private static String handleJsonRpc(String body) {
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.startsWith("[")) {
            JSONArray out = new JSONArray();
            try {
                JSONArray arr = new JSONArray(trimmed);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject req = arr.optJSONObject(i);
                    if (req == null) {
                        continue;
                    }
                    JSONObject resp = processOne(req);
                    if (resp != null) {
                        out.put(resp);
                    }
                }
            } catch (Exception e) {
                return rpcErrorRaw(JSONObject.NULL, -32700, "Parse error");
            }
            return out.length() == 0 ? null : out.toString();
        }
        JSONObject req;
        try {
            req = new JSONObject(trimmed);
        } catch (Exception e) {
            return rpcErrorRaw(JSONObject.NULL, -32700, "Parse error");
        }
        JSONObject resp = processOne(req);
        return resp == null ? null : resp.toString();
    }

    private static JSONObject processOne(JSONObject req) {
        boolean notification = !req.has("id");
        Object id = req.has("id") ? req.opt("id") : JSONObject.NULL;
        String method = req.optString("method", "");
        JSONObject params = req.optJSONObject("params");
        try {
            if (method.startsWith("notifications/") || notification) {
                // 通知无需响应；若客户端错误地带了 id，也回一个空结果
                if (notification) {
                    return null;
                }
                return rpcResult(id, new JSONObject());
            }
            switch (method) {
                case "initialize":
                    return rpcResult(id, initializeResult(params));
                case "ping":
                    return rpcResult(id, new JSONObject());
                case "tools/list":
                    return rpcResult(id, toolsListResult());
                case "tools/call":
                    return rpcResult(id, toolsCallResult(params));
                case "resources/list":
                case "resources/templates/list":
                case "prompts/list":
                    return rpcErrorObject(id, -32601, "Method not found");
                default:
                    return rpcErrorObject(id, -32601, "Method not found: " + method);
            }
        } catch (RpcError e) {
            return rpcErrorObject(id, e.code, e.getMessage());
        } catch (Throwable t) {
            return rpcErrorObject(id, -32603, "Internal error: " + t);
        }
    }

    private static JSONObject rpcResult(Object id, JSONObject result) {
        JSONObject r = new JSONObject();
        try {
            r.put("jsonrpc", "2.0");
            r.put("id", id);
            r.put("result", result);
        } catch (Exception ignored) {
        }
        return r;
    }

    private static JSONObject rpcErrorObject(Object id, int code, String msg) {
        JSONObject r = new JSONObject();
        try {
            JSONObject err = new JSONObject();
            err.put("code", code);
            err.put("message", msg == null ? "error" : msg);
            r.put("jsonrpc", "2.0");
            r.put("id", id == null ? JSONObject.NULL : id);
            r.put("error", err);
        } catch (Exception e) {
            try {
                r.put("jsonrpc", "2.0");
                r.put("id", JSONObject.NULL);
                r.put("error", new JSONObject().put("code", -32603).put("message", "error"));
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    private static String rpcErrorRaw(Object id, int code, String msg) {
        try {
            return rpcErrorObject(id, code, msg).toString();
        } catch (Exception e) {
            return "{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32603,\"message\":\"error\"},\"id\":null}";
        }
    }

    private static final class RpcError extends Exception {
        final int code;

        RpcError(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static JSONObject initializeResult(JSONObject params) throws Exception {
        String reqVer = params == null ? "" : params.optString("protocolVersion", "");
        String ver = "2025-06-18";
        if ("2024-11-05".equals(reqVer) || "2025-03-26".equals(reqVer)
                || "2025-06-18".equals(reqVer) || "2025-11-25".equals(reqVer)) {
            ver = reqVer;
        }
        JSONObject tools = new JSONObject();
        tools.put("listChanged", false);
        JSONObject caps = new JSONObject();
        caps.put("tools", tools);
        JSONObject info = new JSONObject();
        info.put("name", "Magpie-skills");
        info.put("version", "1.0.0");
        JSONObject r = new JSONObject();
        r.put("protocolVersion", ver);
        r.put("capabilities", caps);
        r.put("serverInfo", info);
        r.put("instructions",
                "Magpie资源库技能。开始任务前先调用 Magpie_skill_list（可传 query 过滤）查看可用技能；"
                        + "匹配的技能用 Magpie_skill_get 读取完整 SKILL.md 并遵守其中步骤；"
                        + "需要技能目录里的附件或脚本时用 Magpie_skill_file 读取。"
                        + "只在需要时加载，不要一次读取全部技能。");
        return r;
    }

    private static JSONObject toolsListResult() throws Exception {
        JSONArray tools = new JSONArray();

        JSONObject listSchema = new JSONObject();
        listSchema.put("type", "object");
        JSONObject listProps = new JSONObject();
        JSONObject q = new JSONObject();
        q.put("type", "string");
        q.put("description", "可选关键词过滤，按技能名称或描述匹配");
        listProps.put("query", q);
        listSchema.put("properties", listProps);
        tools.put(toolDef("Magpie_skill_list",
                "列出Magpie资源库中已安装的技能（名称 + 简介）。开始编码、设计、写作等任务前先调用；"
                        + "可用 query 按关键词过滤，避免一次看全部。",
                listSchema));

        JSONObject getSchema = new JSONObject();
        getSchema.put("type", "object");
        JSONObject getProps = new JSONObject();
        JSONObject getQ = new JSONObject();
        getQ.put("type", "string");
        getQ.put("description", "技能名称，例如 animate（先用 Magpie_skill_list 查询）");
        getProps.put("name", getQ);
        getSchema.put("properties", getProps);
        JSONArray getReq = new JSONArray();
        getReq.put("name");
        getSchema.put("required", getReq);
        tools.put(toolDef("Magpie_skill_get",
                "读取指定技能的完整 SKILL.md 说明与附件清单；拿到后按说明执行任务。",
                getSchema));

        JSONObject fileSchema = new JSONObject();
        fileSchema.put("type", "object");
        JSONObject fileProps = new JSONObject();
        JSONObject fName = new JSONObject();
        fName.put("type", "string");
        fName.put("description", "技能名称");
        fileProps.put("name", fName);
        JSONObject fPath = new JSONObject();
        fPath.put("type", "string");
        fPath.put("description", "相对技能目录的附件路径，如 references/x.md 或 scripts/x.sh");
        fileProps.put("path", fPath);
        fileSchema.put("properties", fileProps);
        JSONArray fReq = new JSONArray();
        fReq.put("name");
        fReq.put("path");
        fileSchema.put("required", fReq);
        tools.put(toolDef("Magpie_skill_file",
                "读取某个技能目录内的附件或脚本（只读，文本文件，最大 300KB）。",
                fileSchema));

        JSONObject r = new JSONObject();
        r.put("tools", tools);
        return r;
    }

    private static JSONObject toolDef(String name, String desc, JSONObject schema) throws Exception {
        JSONObject t = new JSONObject();
        t.put("name", name);
        t.put("description", desc);
        t.put("inputSchema", schema);
        return t;
    }

    private static JSONObject toolsCallResult(JSONObject params) throws Exception {
        if (params == null) {
            throw new RpcError(-32602, "missing params");
        }
        String name = params.optString("name", "");
        JSONObject args = params.optJSONObject("arguments");
        if (args == null) {
            args = new JSONObject();
        }
        JSONObject result;
        switch (name) {
            case "Magpie_skill_list":
                result = doSkillList(args);
                break;
            case "Magpie_skill_get":
                result = doSkillGet(args);
                break;
            case "Magpie_skill_file":
                result = doSkillFile(args);
                break;
            default:
                throw new RpcError(-32602, "Unknown tool: " + name);
        }
        return result;
    }

    private static JSONObject toolText(String text) throws Exception {
        JSONArray content = new JSONArray();
        JSONObject c = new JSONObject();
        c.put("type", "text");
        c.put("text", text);
        content.put(c);
        JSONObject r = new JSONObject();
        r.put("content", content);
        return r;
    }

    private static JSONObject toolError(String text) throws Exception {
        JSONObject r = toolText(text);
        r.put("isError", true);
        return r;
    }

    // ------------------------------------------------------------------
    // 技能库读取
    // ------------------------------------------------------------------

    private static File skillsRoot(Context ctx) {
        if (ctx == null) {
            return null;
        }
        return new File(GatewayService.dataDir(ctx), "library" + File.separator + "skills");
    }

    private static final class SkillMeta {
        String dirName;
        String name;
        String description;
    }

    private static List<SkillMeta> readAllSkills(Context ctx) {
        List<SkillMeta> out = new ArrayList<>();
        File root = skillsRoot(ctx);
        File[] dirs = root == null ? null : root.listFiles();
        if (dirs == null) {
            return out;
        }
        for (File d : dirs) {
            if (d == null || !d.isDirectory()) {
                continue;
            }
            File mdFile = new File(d, "SKILL.md");
            if (!mdFile.isFile()) {
                continue;
            }
            String head = readText(mdFile, 16000);
            String[] meta = parseMeta(head == null ? "" : head, d.getName());
            SkillMeta m = new SkillMeta();
            m.dirName = d.getName();
            m.name = meta[0];
            m.description = meta[1];
            out.add(m);
        }
        Collections.sort(out, (a, b) -> a.dirName.compareToIgnoreCase(b.dirName));
        return out;
    }

    private static JSONObject doSkillList(JSONObject args) throws Exception {
        Context ctx = appCtx;
        String query = args.optString("query", "").trim().toLowerCase(Locale.ROOT);
        List<SkillMeta> all = readAllSkills(ctx);
        JSONArray arr = new JSONArray();
        for (SkillMeta m : all) {
            if (!query.isEmpty()) {
                String hay = (m.name + "\n" + m.description + "\n" + m.dirName)
                        .toLowerCase(Locale.ROOT);
                boolean ok = true;
                for (String word : query.split("\\s+")) {
                    if (!word.isEmpty() && !hay.contains(word)) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) {
                    continue;
                }
            }
            JSONObject o = new JSONObject();
            o.put("name", m.dirName);
            String desc = m.description == null ? "" : m.description.trim();
            if (desc.length() > MAX_DESC) {
                desc = desc.substring(0, MAX_DESC) + "…";
            }
            if (!desc.isEmpty()) {
                o.put("description", desc);
            }
            arr.put(o);
        }
        JSONObject out = new JSONObject();
        out.put("skills", arr);
        out.put("count", arr.length());
        if (all.isEmpty()) {
            out.put("note", "资源库里还没有技能：请先在Magpie控制后台 → 资源库 → 技能里安装。");
        } else {
            out.put("note", "用 Magpie_skill_get(name=...) 读取选中技能的完整说明。");
        }
        return toolText(out.toString());
    }

    private static JSONObject doSkillGet(JSONObject args) throws Exception {
        Context ctx = appCtx;
        String name = args.optString("name", "").trim();
        File dir = skillDir(ctx, name);
        if (dir == null) {
            return toolError("找不到技能：" + (name.isEmpty() ? "(空)" : name)
                    + "。请先调用 Magpie_skill_list 查看可用技能。");
        }
        File mdFile = new File(dir, "SKILL.md");
        String md = readText(mdFile, MAX_SKILL_MD);
        if (md == null) {
            return toolError("技能 " + name + " 缺少 SKILL.md。");
        }
        boolean truncated = false;
        try {
            if (mdFile.length() > MAX_SKILL_MD) {
                truncated = true;
            }
        } catch (Throwable ignored) {
        }
        String[] meta = parseMeta(md, dir.getName());
        JSONObject out = new JSONObject();
        out.put("name", name);
        out.put("title", meta[0]);
        if (meta[1] != null && !meta[1].isEmpty()) {
            out.put("description", meta[1]);
        }
        JSONArray files = listFiles(dir, MAX_FILES);
        if (files.length() > 0) {
            out.put("files", files);
        }
        out.put("skill_md", md);
        if (truncated) {
            out.put("truncated", true);
        }
        out.put("note", "先按 skill_md 的步骤执行；需要附件用 Magpie_skill_file(name, path) 读取。");
        return toolText(out.toString());
    }

    private static JSONObject doSkillFile(JSONObject args) throws Exception {
        Context ctx = appCtx;
        String name = args.optString("name", "").trim();
        String rel = args.optString("path", "").trim();
        if (rel.isEmpty()) {
            return toolError("缺少 path。");
        }
        File dir = skillDir(ctx, name);
        if (dir == null) {
            return toolError("找不到技能：" + name);
        }
        if (rel.startsWith("/") || rel.startsWith("\\") || rel.contains("..")) {
            return toolError("路径不合法（只允许技能目录内的相对路径）。");
        }
        File target = new File(dir, rel);
        String dc;
        String tc;
        try {
            dc = dir.getCanonicalPath();
            tc = target.getCanonicalPath();
        } catch (IOException e) {
            return toolError("路径不合法。");
        }
        if (!tc.startsWith(dc + File.separator)) {
            return toolError("路径越出技能目录，已拒绝。");
        }
        if (!target.isFile()) {
            return toolError("文件不存在：" + rel);
        }
        if (target.length() > MAX_SKILL_FILE) {
            return toolError("文件太大（" + target.length() + " 字节，上限 " + MAX_SKILL_FILE + "）。");
        }
        String text = readText(target, MAX_SKILL_FILE);
        if (text == null) {
            return toolError("读不到文件：" + rel);
        }
        if (text.indexOf('\0') >= 0) {
            return toolError("这是二进制文件，不支持直接读取。");
        }
        JSONObject out = new JSONObject();
        out.put("name", name);
        out.put("path", rel);
        out.put("content", text);
        return toolText(out.toString());
    }

    private static File skillDir(Context ctx, String name) {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                || name.contains("..") || name.startsWith(".")) {
            return null;
        }
        File root = skillsRoot(ctx);
        if (root == null || !root.isDirectory()) {
            return null;
        }
        File d = new File(root, name);
        try {
            String rc = root.getCanonicalPath();
            String dc = d.getCanonicalPath();
            if (!dc.startsWith(rc + File.separator) || !d.isDirectory()) {
                return null;
            }
            return d;
        } catch (IOException e) {
            return null;
        }
    }

    private static JSONArray listFiles(File dir, int max) {
        JSONArray out = new JSONArray();
        collectFiles(dir, dir, out, max);
        return out;
    }

    private static void collectFiles(File base, File cur, JSONArray out, int max) {
        if (out.length() >= max) {
            return;
        }
        File[] kids = cur.listFiles();
        if (kids == null) {
            return;
        }
        List<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, kids);
        Collections.sort(sorted, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : sorted) {
            if (out.length() >= max) {
                return;
            }
            if (f.isDirectory()) {
                collectFiles(base, f, out, max);
            } else if (f.isFile()) {
                try {
                    String rel = f.getCanonicalPath().substring(base.getCanonicalPath().length() + 1);
                    if (!"SKILL.md".equals(rel)) {
                        out.put(rel.replace(File.separatorChar, '/'));
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readText(File file, int max) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int total = 0;
            int r;
            while ((r = fis.read(b)) > 0) {
                int take = Math.min(r, max - total);
                if (take > 0) {
                    buf.write(b, 0, take);
                    total += take;
                }
                if (total >= max) {
                    break;
                }
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解析 SKILL.md 的 YAML frontmatter（name/description，支持 >、| 折叠多行）。 */
    private static String[] parseMeta(String md, String fallbackName) {
        String text = md == null ? "" : md.replace("\r\n", "\n").replace('\r', '\n');
        String name = "";
        String desc = "";
        int bodyStart = 0;
        if (text.startsWith("---\n")) {
            int end = text.indexOf("\n---", 4);
            if (end > 0) {
                String fm = text.substring(4, end);
                String[] lines = fm.split("\n", -1);
                int i = 0;
                while (i < lines.length) {
                    String line = lines[i];
                    if (line.startsWith("name:")) {
                        name = unquote(line.substring(5).trim());
                    } else if (line.startsWith("description:")) {
                        String first = line.substring(12).trim();
                        if (first.matches("[>|][+-]?") || first.matches("[>|][+-]?\\s*")) {
                            StringBuilder sb = new StringBuilder();
                            int j = i + 1;
                            while (j < lines.length) {
                                String l = lines[j];
                                if (l.trim().isEmpty()) {
                                    j++;
                                    continue;
                                }
                                if (!(l.startsWith(" ") || l.startsWith("\t"))) {
                                    break;
                                }
                                if (sb.length() > 0) {
                                    sb.append(' ');
                                }
                                sb.append(l.trim());
                                j++;
                            }
                            desc = sb.toString();
                            i = j;
                            continue;
                        }
                        desc = unquote(first);
                    }
                    i++;
                }
                bodyStart = end + 4;
            }
        }
        if (name.isEmpty()) {
            name = fallbackName == null ? "" : fallbackName;
        }
        if (desc.isEmpty()) {
            String body = bodyStart < text.length() ? text.substring(bodyStart) : text;
            for (String l : body.split("\n")) {
                String s = l.trim();
                if (s.isEmpty() || s.startsWith("#") || s.startsWith("```")) {
                    continue;
                }
                desc = s;
                break;
            }
        }
        return new String[]{name, desc};
    }

    private static String unquote(String s) {
        if (s == null) {
            return "";
        }
        String v = s.trim();
        if (v.length() >= 2) {
            char a = v.charAt(0);
            char b = v.charAt(v.length() - 1);
            if ((a == '"' && b == '"') || (a == '\'' && b == '\'')) {
                return v.substring(1, v.length() - 1);
            }
        }
        return v;
    }
}
