package com.magpie.android;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 本机 HTTP / CONNECT 代理 —— 存在的唯一理由：DNS。
 *
 * <p>magpie 是 CGO 关掉的静态 Go 程序，域名解析走 Go 自己那套：读
 * {@code /etc/resolv.conf}，读不到就退回 {@code 127.0.0.1:53} 和 {@code ::1:53}
 * （Android 上没人监听，于是日志里一片
 * {@code lookup usemagpie.ai on [::1]:53: connection refused}）。
 *
 * <p>Android 的解析要经过 netd，Go 的纯解析器不会用；而普通 App 也绑不了 53 端口
 * （{@code ip_unprivileged_port_start = 1024}）。所以换个方向：让 magpie 的
 * <b>HTTP 请求</b>走这个本机代理，域名交给 Java 的 {@link InetSocketAddress}
 * 解析 —— 那走的就是系统 netd，能正常出网。magpie 的 netproxy 在没设 Proxy 时
 * 会读环境变量，所以 GatewayService 只要往子进程的环境里塞
 * {@code HTTPS_PROXY} / {@code HTTP_PROXY} 就生效，magpie 自己的设置一个字都不用改。
 *
 * <p>HTTPS 走 {@code CONNECT} 隧道（不解密，纯转发字节），明文 HTTP 把
 * 请求行从 absolute-form 改回 origin-form 再转发。
 */
public final class LocalProxy {

    private static final String TAG = "MagpieProxy";

    /**
     * 建连阶段的读超时（毫秒）。
     *
     * <p>只用于「读请求行 / 读请求头 / 连上游」这些握手动作。隧道一旦建立就把超时
     * 置 0，流式响应不受限制 —— 否则长回答会在 60 秒处被自己掐断。
     */
    private static final int HANDSHAKE_TIMEOUT_MS = 60_000;

    /** 试这些端口，第一个能绑上的就是它。 */
    private static final int FIRST_PORT = 7899;
    private static final int LAST_PORT = 7919;

    private static LocalProxy current;

    private final ServerSocket server;
    private final int port;
    private final ExecutorService pool;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private Thread accept;

    private LocalProxy(ServerSocket server, int port) {
        this.server = server;
        this.port = port;
        this.pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "magpie-proxy");
            t.setDaemon(true);
            return t;
        });
    }

    /** 已经在跑就复用，否则挑一个空闲端口起来。返回代理地址。 */
    public static synchronized String ensure() throws IOException {
        if (current != null && current.running.get()) {
            return current.url();
        }
        IOException last = null;
        for (int p = FIRST_PORT; p <= LAST_PORT; p++) {
            ServerSocket s = new ServerSocket();
            try {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), p));
            } catch (IOException e) {
                last = e;
                try {
                    s.close();
                } catch (IOException ignored) {
                }
                continue;
            }
            current = new LocalProxy(s, p);
            current.begin();
            Log.i(TAG, "本地代理起来了：http://127.0.0.1:" + p);
            return current.url();
        }
        throw last == null ? new IOException("没有空闲端口给本地代理") : last;
    }

    public static synchronized void stop() {
        LocalProxy p = current;
        current = null;
        if (p != null) {
            p.close();
        }
    }

    private String url() {
        return "http://127.0.0.1:" + port;
    }

    private void begin() {
        accept = new Thread(() -> {
            while (running.get()) {
                try {
                    final Socket c = server.accept();
                    pool.execute(() -> serve(c));
                } catch (IOException e) {
                    if (running.get()) {
                        Log.w(TAG, "accept 失败: " + e);
                    }
                    return;
                }
            }
        }, "magpie-proxy-accept");
        accept.setDaemon(true);
        accept.start();
    }

    private void close() {
        running.set(false);
        try {
            server.close();
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
        Log.i(TAG, "本地代理停了");
    }

    // ------------------------------------------------------------------

    /**
     * 处理一条客户端连接。
     *
     * <p><b>超时的语义要分清</b>（2026-12-14 修）：
     * <ul>
     *   <li><b>建连阶段</b>（读请求行、读请求头、连上游）确实该有超时 ——
     *       对端不说话就是有问题，短超时能快速释放。</li>
     *   <li><b>隧道建好之后</b>，这条连接的生命周期由调用方（内核 / agent）决定，
     *       代理<b>绝不能</b>用自己的读超时去判定「对方发完了」。流式回答时
     *       请求体早就发完，内核在等响应、不再发数据，一超时就等于把正在传的
     *       正文掐断（表现为 {@code connection lost mid-reply (ECONNRESET)}，
     *       而且每次都精确卡在 60 秒）。</li>
     * </ul>
     *
     * <p>所以：建连用短超时，进入隧道后置 0（不限），靠 TCP keepalive 探活 +
     * EOF 收尾。这和 magpie 官方（Go 直连、http.Client 不设读超时）的语义一致。
     */
    private void serve(Socket client) {
        Socket up = null;
        try {
            // 建连阶段：60 秒足够读完一个请求头
            client.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            client.setTcpNoDelay(true);
            client.setKeepAlive(true);
            InputStream in = new BufferedInputStream(client.getInputStream(), 8192);
            OutputStream out = client.getOutputStream();

            String request = readLine(in);
            if (request == null || request.length() == 0) {
                return;
            }
            StringBuilder head = new StringBuilder();
            String line;
            int guard = 0;
            while ((line = readLine(in)) != null && line.length() > 0) {
                if (++guard > 200) {
                    return;
                }
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("proxy-connection:")) {
                    continue; // 只对代理有意义的头，别带给上游
                }
                head.append(line).append("\r\n");
            }

            String[] parts = request.split(" ");
            if (parts.length < 3) {
                writeError(out, "400 Bad Request", "bad request line");
                return;
            }
            boolean connect = "CONNECT".equalsIgnoreCase(parts[0]);
            // 连接指令与请求头已读完，客户端侧也不再限时（同 up.setSoTimeout(0) 的理由）
            client.setSoTimeout(0);
            String host;
            int port;
            String originPath = null;

            if (connect) {
                String target = parts[1];
                int colon = target.lastIndexOf(':');
                host = colon > 0 ? target.substring(0, colon) : target;
                port = colon > 0 ? port(target.substring(colon + 1), 443) : 443;
                if (isLoopbackTarget(host)) {
                    // 这个端口绑在 127.0.0.1 上且没有鉴权，本机任何 App 都能连。
                    // 再允许它代理到回环，就等于给了别人一条跳过「只能从本机
                    // 访问」的通道（能摸到网关、诊断端口、别的本机服务）。
                    // 内核自己的请求都是去公网供应商，不需要代理到回环。
                    writeError(out, "403 Forbidden", "loopback target refused");
                    return;
                }
            } else {
                URI u;
                try {
                    u = URI.create(parts[1]);
                } catch (Exception e) {
                    writeError(out, "400 Bad Request", "bad url");
                    return;
                }
                host = u.getHost();
                port = u.getPort() > 0 ? u.getPort() : 80;
                String path = u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath();
                originPath = u.getRawQuery() == null ? path : path + "?" + u.getRawQuery();
            }
            if (host == null || host.length() == 0) {
                writeError(out, "400 Bad Request", "no host");
                return;
            }

            // 连接上游：优先 IPv4。这台 Wi-Fi 会分到 global IPv6 但实际不通，
            // Java 默认解析后常优先选 IPv6 → 每个连接挂满 20s 超时，插件/上游全卡。
            // 这里自己解析，v4 排前面逐个连（单地址 4s，最多试 2 个地址 = 最多 8s）。
            InetAddress[] addrs;
            try {
                addrs = InetAddress.getAllByName(host);
            } catch (Exception e) {
                throw new IOException("解析失败 " + host + "：" + e.getMessage());
            }
            java.util.List<InetAddress> ordered = new java.util.ArrayList<>();
            for (InetAddress a : addrs) {
                if (a instanceof java.net.Inet4Address) {
                    ordered.add(a);
                }
            }
            for (InetAddress a : addrs) {
                if (!(a instanceof java.net.Inet4Address)) {
                    ordered.add(a);
                }
            }
            String lastType = "?";
            String lastAddr = "?";
            Exception lastErr = null;
            Socket chosen = null;
            int attempts = 0;
            for (InetAddress a : ordered) {
                if (attempts >= 2) {
                    break; // 最多试 2 个地址，总超时不超过 8s
                }
                attempts++;
                boolean v4 = a instanceof java.net.Inet4Address;
                long at0 = System.nanoTime();
                Socket s = new Socket();
                try {
                    s.setTcpNoDelay(true);
                    s.connect(new InetSocketAddress(a, port), 4000);
                    chosen = s;
                    Log.i(TAG, "上游 " + host + ":" + port + " 走 "
                            + (v4 ? "v4" : "v6") + " " + a.getHostAddress());
                    AppTrace.add("proxy", host + ":" + port + " " + (v4 ? "v4" : "v6")
                            + " ok " + AppTrace.msSince(at0) + "ms");
                    break;
                } catch (Exception e) {
                    lastErr = e;
                    lastType = v4 ? "v4" : "v6";
                    lastAddr = a.getHostAddress();
                    AppTrace.add("proxy", host + ":" + port + " " + (v4 ? "v4" : "v6")
                            + " fail " + e.getClass().getSimpleName()
                            + " " + AppTrace.msSince(at0) + "ms");
                    try {
                        s.close();
                    } catch (IOException ignored) {
                    }
                }
            }
            if (chosen == null) {
                throw new IOException("连接上游失败 " + host + ":" + port
                        + "（最后尝试 " + lastType + " " + lastAddr + "："
                        + (lastErr == null ? "无可用地址" : lastErr) + "）");
            }
            up = chosen;
            // 上游建连后同样不该用读超时判死，理由见 serve() 的注释
            up.setSoTimeout(0);
            up.setKeepAlive(true);
            up.setTcpNoDelay(true);

            if (connect) {
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("UTF-8"));
                out.flush();
            } else {
                String rebuilt = parts[0] + " " + originPath + " " + parts[2] + "\r\n"
                        + head + "Connection: close\r\n\r\n";
                up.getOutputStream().write(rebuilt.getBytes("UTF-8"));
                up.getOutputStream().flush();
            }

            // 隧道已建立：从这里开始，两个方向都不设读超时。
            // 请求体发完后内核不会再发数据，那是「正常等待响应」而不是「连接死了」。
            client.setSoTimeout(0);

            final Socket upstream = up;
            Thread toUp = new Thread(() -> copy(in, upstream), "magpie-proxy-up");
            toUp.setDaemon(true);
            toUp.start();
            copy(up.getInputStream(), out);
            try {
                toUp.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException e) {
            Log.i(TAG, "一条连接结束: " + e);
        } finally {
            closeQuietly(up);
            closeQuietly(client);
        }
    }

    /**
     * 单向转发，读到 EOF 才半关闭目标。
     *
     * <p><b>为什么不能无条件 shutdownOutput()</b>：以前这里放在 finally 里，
     * 于是「读超时」也会触发半关闭 —— 上游会以为客户端不要了，直接断开，
     * 正在传的正文就断在半截。现在只有真正读到 EOF（对端确实发完了）才半关闭；
     * 其它异常（含超时）只记录，不动目标连接的写方向。
     */
    private static void copy(InputStream in, Socket to) {
        boolean eof = false;
        try {
            copy(in, to.getOutputStream());
            eof = true;      // copy 正常返回 = 读到 EOF
        } catch (IOException e) {
            Log.i(TAG, "转发中断（不半关闭）: " + e);
        } finally {
            if (eof) {
                try {
                    to.shutdownOutput();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * 原样搬运字节直到 EOF。
     *
     * <p>EOF（返回 -1）正常返回；读/写异常向外抛，让调用方决定要不要收尾。
     * 以前这里把异常吞了，调用方分不清「对端发完了」和「出错了」。
     */
    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            out.flush();
        }
    }

    private static void writeError(OutputStream out, String status, String body) {
        try {
            String s = "HTTP/1.1 " + status + "\r\n"
                    + "Content-Type: text/plain\r\n"
                    + "Content-Length: " + body.length() + "\r\n"
                    + "Connection: close\r\n\r\n" + body;
            out.write(s.getBytes("UTF-8"));
            out.flush();
        } catch (IOException ignored) {
        }
    }

    /** 读一行（到 \n），去掉行尾的 \r。最多 8 KB，防跑偏。 */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                break;
            }
            if (c != '\r') {
                buf.write(c);
            }
            if (buf.size() > 8192) {
                throw new IOException("请求头太长");
            }
        }
        if (c == -1 && buf.size() == 0) {
            return null;
        }
        return new String(buf.toByteArray(), "UTF-8");
    }

    /** 目标是不是本机回环（含 IPv6 ::1 与 127.0.0.0/8）。 */
    private static boolean isLoopbackTarget(String host) {
        if (host == null) {
            return true;
        }
        String h = host.trim().toLowerCase(java.util.Locale.US);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.isEmpty() || "localhost".equals(h) || "::1".equals(h)
                || "0.0.0.0".equals(h)) {
            return true;
        }
        if (h.startsWith("127.")) {
            return true;
        }
        try {
            java.net.InetAddress a = java.net.InetAddress.getByName(h);
            return a != null && a.isLoopbackAddress();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int port(String s, int fallback) {
        try {
            int p = Integer.parseInt(s.trim());
            return p > 0 && p < 65536 ? p : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
