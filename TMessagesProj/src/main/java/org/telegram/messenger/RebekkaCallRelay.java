package org.telegram.messenger;

import org.json.JSONObject;
import org.telegram.messenger.voip.Instance;
import org.telegram.messenger.rebekka.CallDiagnosticTrace.Event;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * A per-contact-call opaque socket relay. Telegram still owns signaling, DH,
 * peer tags, TURN credentials and encrypted media. This is not a call room or
 * a standalone WebRTC engine. Both bypass controls must be enabled to use it.
 */
public final class RebekkaCallRelay implements Closeable {
    /** Closed, endpoint-free setup classification; never contains socket or server error text. */
    public static final class MappingException extends IOException {
        public final String failureCode;
        private MappingException(String suffix) {
            super("Media route setup unavailable");
            failureCode = "RKC-002-" + suffix;
        }
    }
    /** Fixed local markers only; implementations must never receive packet or endpoint data. */
    public interface DiagnosticObserver { void onEvent(Event event); }
    private static final String URL = "wss://rebekka.zettiks.ru/api/app/media";
    private static final int MAX_ENDPOINTS = 24;
    private static final int MAX_CHANNELS = 32;
    private static final int MAX_CHANNEL_ATTEMPTS = 96;
    private static final int UDP_FRAME = 4096;
    private static final int TCP_FRAME = 16384;
    private static final long MAX_BYTES = 512L * 1024 * 1024;
    private static final long MAX_QUEUE = 65536;
    private static final long MAX_LIFETIME_NS = TimeUnit.HOURS.toNanos(2);
    private static final long IDLE_NS = TimeUnit.SECONDS.toNanos(85);
    private static final long READY_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(15);
    private static final SecureRandom RANDOM = new SecureRandom();
    // Same pinned official resource as the server. Numeric addresses only;
    // DNS resolution must not turn this relay into an arbitrary-destination proxy.
    private static final String[] TELEGRAM_CIDRS = {
        "91.108.56.0/22", "91.108.4.0/22", "91.108.8.0/22", "91.108.16.0/22",
        "91.108.12.0/22", "149.154.160.0/20", "91.105.192.0/23", "91.108.20.0/22",
        "185.76.151.0/24", "2001:b28:f23d::/48", "2001:b28:f23f::/48",
        "2001:67c:4e8::/48", "2001:b28:f23c::/48", "2a0a:f280::/32"
    };

    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean notified = new AtomicBoolean();
    private final AtomicLong transferred = new AtomicLong();
    private final List<LocalEndpoint> listeners = new CopyOnWriteArrayList<>();
    private final List<Channel> channels = new CopyOnWriteArrayList<>();
    private final AtomicBoolean mappedOnce = new AtomicBoolean();
    private final Object channelCreation = new Object();
    private final Runnable onUnavailable;
    private final DiagnosticObserver diagnosticObserver;
    private final EnumSet<Event> diagnosticEvents = EnumSet.noneOf(Event.class);
    private final String bearer;
    private final OkHttpClient client;
    private final long started = System.nanoTime();
    private final ThreadPoolExecutor workers;
    private final ScheduledExecutorService timer;
    private int attempts;
    private volatile long lastUnavailable;

    public RebekkaCallRelay(String bearer, Runnable onUnavailable) throws IOException {
        this(bearer, onUnavailable, null);
    }

    public RebekkaCallRelay(String bearer, Runnable onUnavailable, DiagnosticObserver diagnosticObserver) throws IOException {
        if (bearer == null || !bearer.matches("[A-Za-z0-9_-]{32,128}")) {
            throw new IOException("Media relay authorization is unavailable");
        }
        this.bearer = bearer;
        this.onUnavailable = onUnavailable;
        this.diagnosticObserver = diagnosticObserver;
        workers = new ThreadPoolExecutor(0, MAX_CHANNELS + MAX_ENDPOINTS, 15, TimeUnit.SECONDS,
                new SynchronousQueue<>(), task -> {
                    Thread thread = new Thread(task, "RebekkaCallRelayIO");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        timer = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "RebekkaCallRelayTimer");
            thread.setDaemon(true);
            return thread;
        });
        client = clientBuilder().build();
        timer.scheduleAtFixedRate(this::checkHealth, 1, 1, TimeUnit.SECONDS);
    }

    /**
     * Permit another platform-resolved address before the WebSocket upgrade. An
     * unreachable first IPv6/IPv4 route must not strand media after call-access
     * has already succeeded on another address. OkHttp never reconnects an
     * established WebSocket or replays its binary media frames. Redirects remain
     * forbidden, TLS remains standard, and the channel's ready watchdog bounds
     * all attempts together.
     */
    static OkHttpClient.Builder clientBuilder() {
        return new OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(true)
                .connectTimeout(5, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS).pingInterval(25, TimeUnit.SECONDS);
    }

    /** At most one of each category per relay; a diagnostic failure never changes transport. */
    private void diagnostic(Event event) {
        if (diagnosticObserver == null) return;
        try {
            synchronized (diagnosticEvents) {
                if (!diagnosticEvents.add(event)) return;
            }
            diagnosticObserver.onEvent(event);
        } catch (Throwable ignored) { /* Observation must not fail a media channel. */ }
    }

    /** Must run before creating the native call. Never returns a direct endpoint. */
    public Instance.Endpoint[] mapEndpoints(Instance.Endpoint[] original) throws IOException {
        if (closed.get() || !mappedOnce.compareAndSet(false, true) || original == null || original.length == 0
                || original.length > MAX_ENDPOINTS) {
            close();
            throw new MappingException("ENDPOINTS");
        }
        List<Instance.Endpoint> mapped = new ArrayList<>();
        boolean bindFailed = false;
        try {
            for (Instance.Endpoint item : original) {
                if (item == null) continue;
                String host = approvedNumericHost(item.ipv4) ? item.ipv4
                        : approvedNumericHost(item.ipv6) ? item.ipv6 : null;
                if (host == null || !approvedPort(item.port)) {
                    // Telegram supplies alternatives, not a set of mandatory routes.
                    // An unusable candidate must not discard the approved alternatives;
                    // it must also never be passed through to native as a direct route.
                    continue;
                }
                // Android's JNI maps phoneConnectionWebrtc to UDP TURN. Legacy
                // reflector endpoints carry their own advertised TCP bit.
                String protocol = !item.isRtc && (item.tcp || item.type == Instance.ENDPOINT_TYPE_TCP_RELAY) ? "tcp" : "udp";
                LocalEndpoint listener;
                try { listener = bindEndpoint(host, item.port, protocol); }
                catch (IOException unavailable) { bindFailed = true; continue; }
                listeners.add(listener);
                if (closed.get()) {
                    listener.close(); listeners.remove(listener);
                    throw new IOException("Media relay is closed");
                }
                Instance.Endpoint copy = new Instance.Endpoint(item.isRtc, item.id,
                        listener.address.getHostAddress(), "", listener.localPort, item.type,
                        item.peerTag, item.turn, item.stun, item.username, item.password, protocol.equals("tcp"));
                copy.reflectorId = item.reflectorId;
                copy.originalPort = item.port;
                mapped.add(copy);
            }
            if (mapped.isEmpty()) throw new MappingException(bindFailed ? "BIND" : "ENDPOINTS");
            for (LocalEndpoint listener : listeners) {
                if (!execute(listener::receive)) throw new MappingException("WORKERS");
            }
            return mapped.toArray(new Instance.Endpoint[0]);
        } catch (Throwable error) {
            close();
            if (error instanceof IOException) throw (IOException) error;
            throw new IOException("Could not reserve the media relay listener");
        }
    }

    private LocalEndpoint bindEndpoint(String host, int port, String protocol) throws IOException {
        for (int attempt = 0; attempt < 12; attempt++) {
            // Native keeps the original protocol port separately from this socket.
            byte[] bytes = {(byte) 127, (byte) (32 + RANDOM.nextInt(96)),
                    (byte) RANDOM.nextInt(256), (byte) (1 + RANDOM.nextInt(254))};
            InetAddress address = InetAddress.getByAddress(bytes);
            boolean used = false;
            for (LocalEndpoint listener : listeners) if (listener.address.equals(address)) { used = true; break; }
            if (used) continue;
            try { return new LocalEndpoint(address, host, port, protocol); }
            catch (IOException ignored) { /* Try a different reserved loopback IP. */ }
        }
        // If a device rejects loopback aliases, also try the canonical address.
        // Ephemeral ports still distinguish every native candidate (the native
        // relay-port factory matches address AND port), without a wildcard bind.
        try { return new LocalEndpoint(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), host, port, protocol); }
        catch (IOException ignored) { }
        throw new IOException("Could not reserve a local media listener");
    }

    public static boolean approvedPort(int port) {
        return port >= 1024 && port <= 65535 || port == 443 || port == 599;
    }

    public static boolean approvedNumericHost(String host) {
        if (host == null || host.isEmpty() || host.length() > 64 || host.indexOf('%') >= 0
                || !host.matches("[0-9a-fA-F:.]+")) return false;
        try {
            // Colon is mandatory for IPv6; strict dotted quads for IPv4. Neither
            // branch permits a hostname, integer IPv4 notation or a zone id.
            if (host.indexOf(':') < 0) {
                String[] fields = host.split("\\.", -1);
                if (fields.length != 4) return false;
                for (String field : fields) {
                    if (!field.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(field) > 255) return false;
                }
            }
            byte[] value = InetAddress.getByName(host).getAddress();
            if (host.indexOf(':') >= 0 && value.length != 16) return false;
            for (String cidr : TELEGRAM_CIDRS) {
                int slash = cidr.indexOf('/');
                byte[] network = InetAddress.getByName(cidr.substring(0, slash)).getAddress();
                if (value.length != network.length) continue;
                int bits = Integer.parseInt(cidr.substring(slash + 1));
                boolean matches = true;
                for (int i = 0; i < value.length && bits > 0; i++, bits -= 8) {
                    int mask = 0xff << (8 - Math.min(bits, 8));
                    if ((value[i] & mask) != (network[i] & mask)) { matches = false; break; }
                }
                if (matches) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    /**
     * A TURN 300 redirect would make native TURN create a socket outside our
     * original loopback mapping. Reject that unsupported control response rather
     * than silently exposing a direct route. This reads only the public STUN
     * header/error code, not encrypted media or TURN/Telegram credentials.
     */
    static boolean containsTurnRedirect(ByteString bytes) {
        if (bytes.size() < 20 || (bytes.getByte(0) & 0xc0) != 0
                || (bytes.getByte(4) & 0xff) != 0x21 || (bytes.getByte(5) & 0xff) != 0x12
                || (bytes.getByte(6) & 0xff) != 0xa4 || (bytes.getByte(7) & 0xff) != 0x42) return false;
        int length = (bytes.getByte(2) & 0xff) * 256 + (bytes.getByte(3) & 0xff);
        if ((length & 3) != 0 || length + 20 != bytes.size()) return false;
        for (int offset = 20; offset + 4 <= bytes.size();) {
            int type = (bytes.getByte(offset) & 0xff) * 256 + (bytes.getByte(offset + 1) & 0xff);
            int size = (bytes.getByte(offset + 2) & 0xff) * 256 + (bytes.getByte(offset + 3) & 0xff);
            if (offset + 4 + size > bytes.size()) return false;
            if (type == 0x0009 && size >= 4
                    && (bytes.getByte(offset + 6) & 7) == 3 && bytes.getByte(offset + 7) == 0) return true;
            offset += 4 + ((size + 3) & ~3);
        }
        return false;
    }

    private boolean execute(Runnable task) {
        if (closed.get()) return false;
        try { workers.execute(task); return true; }
        catch (RuntimeException error) { return false; }
    }

    private Channel newChannel(LocalEndpoint endpoint, Socket tcp, SocketAddress peer) {
        Channel channel = null;
        synchronized (channelCreation) {
            if (!closed.get() && channels.size() < MAX_CHANNELS && attempts < MAX_CHANNEL_ATTEMPTS) {
                attempts++;
                channel = new Channel(endpoint, tcp, peer);
                channels.add(channel);
            }
        }
        // ICE may probe more interfaces/candidates than the bounded channel
        // budget. Refuse only the extra candidate, not a healthy existing route.
        if (channel == null) { closeQuietly(tcp); return null; }
        channel.start();
        return channel;
    }

    private void checkHealth() {
        if (closed.get()) return;
        long now = System.nanoTime();
        if (now - started >= MAX_LIFETIME_NS) { unavailable(); return; }
        for (Channel channel : new ArrayList<>(channels)) {
            if (now - channel.lastActivity > IDLE_NS
                    || !channel.ready && now - channel.created > READY_TIMEOUT_NS) channel.finish(true);
        }
        // One failed ICE candidate is normal. Only report unavailable after every
        // currently attempted route has failed and no replacement became active.
        if (lastUnavailable != 0 && channels.isEmpty()
                && now - lastUnavailable >= TimeUnit.SECONDS.toNanos(5)) unavailable();
    }

    private void unavailable() {
        if (!closed.get() && notified.compareAndSet(false, true)) {
            close();
            if (onUnavailable != null) onUnavailable.run();
        }
    }

    public boolean isClosed() { return closed.get(); }
    public int activeChannelCount() { return channels.size(); }
    public int listenerCount() { return listeners.size(); }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        for (LocalEndpoint listener : listeners) listener.close();
        for (Channel channel : new ArrayList<>(channels)) channel.finish(false);
        listeners.clear();
        channels.clear();
        timer.shutdownNow();
        workers.shutdownNow();
        client.dispatcher().cancelAll();
        client.dispatcher().executorService().shutdownNow();
        client.connectionPool().evictAll();
    }

    private static void closeQuietly(Closeable item) {
        if (item != null) try { item.close(); } catch (IOException ignored) { }
    }

    private final class LocalEndpoint implements Closeable {
        final InetAddress address;
        final String remoteHost;
        final int port;
        final int localPort;
        final String protocol;
        final DatagramSocket udp;
        final ServerSocket tcp;
        final Map<SocketAddress, Channel> peers = new ConcurrentHashMap<>();
        LocalEndpoint(InetAddress address, String host, int port, String protocol) throws IOException {
            this.address = address; this.remoteHost = host; this.port = port; this.protocol = protocol;
            if (protocol.equals("udp")) {
                DatagramSocket socket = new DatagramSocket(null);
                try { socket.setReuseAddress(false); socket.bind(new InetSocketAddress(address, 0)); }
                catch (IOException error) { socket.close(); throw error; }
                udp = socket; tcp = null;
                localPort = socket.getLocalPort();
            } else {
                ServerSocket socket = new ServerSocket();
                try { socket.setReuseAddress(false); socket.bind(new InetSocketAddress(address, 0), 8); }
                catch (IOException error) { socket.close(); throw error; }
                tcp = socket; udp = null;
                localPort = socket.getLocalPort();
            }
        }
        void receive() {
            try {
                while (!closed.get()) {
                    if (udp != null) {
                        byte[] data = new byte[UDP_FRAME + 1];
                        DatagramPacket packet = new DatagramPacket(data, data.length);
                        udp.receive(packet);
                        if (packet.getLength() == 0 || packet.getLength() > UDP_FRAME) continue;
                        diagnostic(Event.MEDIA_NATIVE_UDP);
                        Channel channel;
                        channel = peers.get(packet.getSocketAddress());
                        if (channel == null || channel.ended.get()) {
                            channel = newChannel(this, null, packet.getSocketAddress());
                            if (channel != null) peers.put(packet.getSocketAddress(), channel);
                        }
                        if (channel != null) channel.send(ByteString.of(data, 0, packet.getLength()));
                    } else {
                        Socket socket = tcp.accept();
                        diagnostic(Event.MEDIA_NATIVE_TCP);
                        socket.setTcpNoDelay(true);
                        Channel channel = newChannel(this, socket, null);
                        if (channel != null && !execute(channel::readTcp)) channel.finish(true);
                    }
                }
            } catch (IOException error) { if (!closed.get()) unavailable(); }
        }
        @Override public void close() {
            if (udp != null) udp.close();
            closeQuietly(tcp);
            peers.clear();
        }
    }

    private final class Channel extends WebSocketListener {
        final LocalEndpoint endpoint;
        final Socket tcp;
        final SocketAddress udpPeer;
        final AtomicBoolean ended = new AtomicBoolean();
        final long created = System.nanoTime();
        final ArrayDeque<ByteString> pending = new ArrayDeque<>();
        volatile long lastActivity = created;
        volatile boolean ready;
        volatile WebSocket socket;
        long queued;
        Channel(LocalEndpoint endpoint, Socket tcp, SocketAddress udpPeer) {
            this.endpoint = endpoint; this.tcp = tcp; this.udpPeer = udpPeer;
        }
        void start() {
            if (closed.get() || ended.get()) { finish(false); return; }
            try {
                Request request = new Request.Builder().url(URL).header("Authorization", "Bearer " + bearer).build();
                WebSocket ws = client.newWebSocket(request, this);
                socket = ws;
                if (closed.get() || ended.get()) ws.cancel();
            } catch (RuntimeException ignored) { finish(true); }
        }
        @Override public void onOpen(WebSocket ws, Response response) {
            socket = ws;
            if (closed.get() || ended.get()) { ws.cancel(); return; }
            diagnostic(Event.MEDIA_WS_OPEN);
            try {
                JSONObject request = new JSONObject().put("protocol", endpoint.protocol)
                        .put("host", endpoint.remoteHost).put("port", endpoint.port);
                if (!ws.send(request.toString())) finish(true);
            } catch (Exception ignored) { finish(true); }
        }
        @Override public void onMessage(WebSocket ws, String text) {
            synchronized (this) {
                if (closed.get() || ended.get()) return;
                if (ready || text.length() > 256) { finish(true); return; }
                try {
                    JSONObject reply = new JSONObject(text);
                    if (!reply.optBoolean("ready") || !endpoint.protocol.equals(reply.optString("protocol"))) {
                        finish(true); return;
                    }
                } catch (Exception ignored) { finish(true); return; }
                ready = true;
                diagnostic(Event.MEDIA_SERVER_READY);
                lastActivity = System.nanoTime();
                while (!pending.isEmpty() && !ended.get()) write(pending.removeFirst());
                queued = 0;
                notifyAll();
            }
        }
        @Override public void onMessage(WebSocket ws, ByteString bytes) {
            if (closed.get() || ended.get() || !ready) { finish(true); return; }
            int max = tcp == null ? UDP_FRAME : TCP_FRAME;
            if (bytes.size() == 0 || bytes.size() > max || !account(bytes.size())) { finish(true); return; }
            diagnostic(Event.MEDIA_WS_RECEIVED);
            if (tcp == null && containsTurnRedirect(bytes)) { finish(true); return; }
            lastActivity = System.nanoTime();
            try {
                if (tcp == null) {
                    byte[] data = bytes.toByteArray();
                    endpoint.udp.send(new DatagramPacket(data, data.length, udpPeer));
                } else {
                    // Bounded socket send timeout via a watchdog: a stalled native
                    // reader cannot pin an OkHttp callback and retained call forever.
                    final AtomicBoolean done = new AtomicBoolean();
                    java.util.concurrent.ScheduledFuture<?> timeout = timer.schedule(() -> {
                        if (!done.get()) finish(true);
                    }, 10, TimeUnit.SECONDS);
                    try { OutputStream output = tcp.getOutputStream(); output.write(bytes.toByteArray()); }
                    finally { done.set(true); timeout.cancel(false); }
                }
                diagnostic(Event.MEDIA_NATIVE_RETURNED);
            } catch (Exception ignored) { finish(true); }
        }
        synchronized void send(ByteString bytes) {
            if (closed.get() || ended.get()) return;
            if (bytes.size() == 0 || bytes.size() > (tcp == null ? UDP_FRAME : TCP_FRAME)
                    || !account(bytes.size())) { finish(true); return; }
            lastActivity = System.nanoTime();
            if (!ready) {
                if (queued + bytes.size() > MAX_QUEUE || pending.size() >= 64) { finish(true); return; }
                queued += bytes.size(); pending.addLast(bytes);
            } else write(bytes);
        }
        private void write(ByteString bytes) {
            WebSocket ws = socket;
            if (ws == null || ws.queueSize() + bytes.size() > MAX_QUEUE || !ws.send(bytes)) finish(true);
            else diagnostic(Event.MEDIA_WS_SENT);
        }
        void readTcp() {
            try {
                InputStream input = tcp.getInputStream();
                byte[] buffer = new byte[TCP_FRAME];
                for (int count; !closed.get() && !ended.get() && (count = input.read(buffer)) >= 0;) {
                    if (count != 0) send(ByteString.of(buffer, 0, count));
                }
                finish(false);
            } catch (IOException ignored) { finish(!closed.get()); }
        }
        private boolean account(int bytes) {
            if (transferred.addAndGet(bytes) > MAX_BYTES) { unavailable(); return false; }
            return true;
        }
        @Override public void onClosing(WebSocket ws, int code, String reason) { finish(code != 1000); }
        @Override public void onClosed(WebSocket ws, int code, String reason) { finish(code != 1000); }
        @Override public void onFailure(WebSocket ws, Throwable error, Response response) { finish(true); }
        void finish(boolean failed) {
            if (!ended.compareAndSet(false, true)) return;
            if (failed) diagnostic(Event.MEDIA_CHANNEL_FAILED);
            closeQuietly(tcp);
            WebSocket ws = socket;
            if (ws != null) ws.cancel();
            synchronized (this) { pending.clear(); queued = 0; notifyAll(); }
            channels.remove(this);
            if (udpPeer != null) endpoint.peers.remove(udpPeer, this);
            if (failed && !closed.get()) lastUnavailable = System.nanoTime();
        }
    }
}
