package com.custom.naveenflix;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

/**
 * SSLSocketFactory wrapper that forces IPv4 sockets when the host has both A and AAAA records,
 * avoiding IPv6 PMTUD blackholes on ISP networks while preserving TLS SNI and certificate checks.
 */
public final class Ipv4SslSocketFactory extends SSLSocketFactory {
    private static final Ipv4SslSocketFactory INSTANCE = new Ipv4SslSocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory());
    private final SSLSocketFactory delegate;

    private Ipv4SslSocketFactory(SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    public static Ipv4SslSocketFactory get() {
        return INSTANCE;
    }

    public static void apply(HttpURLConnection conn) {
        if (conn instanceof HttpsURLConnection) {
            ((HttpsURLConnection) conn).setSSLSocketFactory(INSTANCE);
        }
    }

    private static InetAddress resolveIpv4(String host) throws UnknownHostException {
        InetAddress[] addrs = InetAddress.getAllByName(host);
        for (InetAddress addr : addrs) {
            if (addr instanceof Inet4Address) {
                return addr;
            }
        }
        if (addrs.length > 0) {
            return addrs[0];
        }
        throw new UnknownHostException("No address for " + host);
    }

    private static Socket connectIpv4(String host, int port, int soTimeoutMs) throws IOException {
        InetAddress[] addrs = InetAddress.getAllByName(host);
        java.util.List<InetAddress> ordered = new java.util.ArrayList<InetAddress>(addrs.length);
        for (InetAddress addr : addrs) {
            if (addr instanceof Inet4Address) ordered.add(addr);
        }
        for (InetAddress addr : addrs) {
            if (!(addr instanceof Inet4Address)) ordered.add(addr);
        }
        if (ordered.isEmpty()) {
            throw new UnknownHostException("No address for " + host);
        }
        IOException lastErr = null;
        int perIpTimeout = ordered.size() > 1 ? 5000 : 8000;
        for (InetAddress addr : ordered) {
            Socket s = new Socket();
            try {
                try {
                    s.setReceiveBufferSize(24576);
                    s.setTcpNoDelay(true);
                } catch (IOException ignored) {}
                s.setSoTimeout(soTimeoutMs > 0 ? soTimeoutMs : 15000);
                s.connect(new InetSocketAddress(addr, port), perIpTimeout);
                return s;
            } catch (IOException e) {
                lastErr = e;
                try { s.close(); } catch (IOException ignored) {}
            }
        }
        throw lastErr != null ? lastErr : new UnknownHostException("Failed to connect to " + host);
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return delegate.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return delegate.createSocket();
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        if (s != null && s.getInetAddress() instanceof Inet6Address) {
            int soTimeout = 15000;
            try {
                soTimeout = s.getSoTimeout();
            } catch (IOException ignored) {
            }
            try {
                s.close();
            } catch (IOException ignored) {
            }
            return delegate.createSocket(connectIpv4(host, port, soTimeout), host, port, true);
        }
        return delegate.createSocket(s, host, port, autoClose);
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return delegate.createSocket(connectIpv4(host, port, 15000), host, port, true);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        Socket s = new Socket();
        s.bind(new InetSocketAddress(localHost, localPort));
        s.connect(new InetSocketAddress(resolveIpv4(host), port), 10000);
        return delegate.createSocket(s, host, port, true);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return delegate.createSocket(host, port);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        return delegate.createSocket(address, port, localAddress, localPort);
    }
}
