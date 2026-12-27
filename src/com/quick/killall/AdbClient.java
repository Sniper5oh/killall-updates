package com.quick.killall;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

public class AdbClient {
    private static final String TAG = "AdbClient";
    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;
    private static final int AUTH_TOKEN = 1, AUTH_SIGNATURE = 2, AUTH_RSAPUBLICKEY = 3;

    private Socket sock;
    private InputStream in;
    private OutputStream out;
    private final KeyPair keyPair;
    private int remoteId;

    public AdbClient(Context ctx) throws Exception {
        SharedPreferences sp = ctx.getSharedPreferences("adb", Context.MODE_PRIVATE);
        if (sp.contains("priv")) {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            keyPair = new KeyPair(
                    kf.generatePublic(new X509EncodedKeySpec(Base64.decode(sp.getString("pub", ""), Base64.DEFAULT))),
                    kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.decode(sp.getString("priv", ""), Base64.DEFAULT))));
        } else {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            keyPair = g.generateKeyPair();
            sp.edit()
                .putString("priv", Base64.encodeToString(keyPair.getPrivate().getEncoded(), Base64.DEFAULT))
                .putString("pub", Base64.encodeToString(keyPair.getPublic().getEncoded(), Base64.DEFAULT))
                .apply();
        }
    }

    private static byte[] toLE(BigInteger v, int size) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[size];
        for (int i = 0; i < size; i++) {
            int src = be.length - 1 - i;
            out[i] = src >= 0 ? be[src] : 0;
        }
        return out;
    }

    private byte[] publicKeyBlob() {
        RSAPublicKey k = (RSAPublicKey) keyPair.getPublic();
        BigInteger n = k.getModulus();
        BigInteger e = k.getPublicExponent();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.modInverse(r32)).mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(n0inv.intValue());
        b.put(toLE(n, 256));
        b.put(toLE(rr, 256));
        b.putInt(e.intValue());
        return b.array();
    }

    private void send(int cmd, int arg0, int arg1, byte[] payload) throws Exception {
        int len = payload == null ? 0 : payload.length;
        long crc = 0;
        if (payload != null) for (byte b : payload) crc += (b & 0xff);
        byte[] hdr = new byte[24];
        int[] v = {cmd, arg0, arg1, len, (int) (crc & 0xffffffffL), ~cmd};
        for (int i = 0; i < 6; i++) {
            hdr[i*4]   = (byte) (v[i] & 0xff);
            hdr[i*4+1] = (byte) ((v[i] >> 8) & 0xff);
            hdr[i*4+2] = (byte) ((v[i] >> 16) & 0xff);
            hdr[i*4+3] = (byte) ((v[i] >> 24) & 0xff);
        }
        out.write(hdr);
        if (payload != null) out.write(payload);
        out.flush();
    }

    private int[] recv(byte[] payload) throws Exception {
        byte[] hdr = new byte[24];
        int got = 0;
        while (got < 24) { int r = in.read(hdr, got, 24 - got); if (r < 0) throw new Exception("eof"); got += r; }
        int[] v = new int[4];
        for (int i = 0; i < 4; i++)
            v[i] = (hdr[i*4]&0xff) | ((hdr[i*4+1]&0xff)<<8) | ((hdr[i*4+2]&0xff)<<16) | ((hdr[i*4+3]&0xff)<<24);
        int magic = (hdr[20]&0xff) | ((hdr[21]&0xff)<<8) | ((hdr[22]&0xff)<<16) | ((hdr[23]&0xff)<<24);
        if (magic != ~v[0]) throw new Exception("bad magic " + Integer.toHexString(v[0]));
        int r2 = 0;
        while (r2 < v[3]) { int r = in.read(payload, r2, v[3] - r2); if (r < 0) break; r2 += r; }
        return v;
    }

    public void connect(String host, int port) throws Exception {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, port), 5000);
        sock.setSoTimeout(30000);
        in = sock.getInputStream();
        out = sock.getOutputStream();
        send(A_CNXN, 0x01000000, 262144, "host::features=shell_v2".getBytes("UTF-8"));
        byte[] payload = new byte[262144];
        int[] m = recv(payload);
        while (m[0] == A_AUTH) {
            byte[] token = new byte[m[3]];
            System.arraycopy(payload, 0, token, 0, m[3]);
            Signature sig = Signature.getInstance("SHA1withRSA");
            sig.initSign(keyPair.getPrivate());
            sig.update(token);
            send(A_AUTH, AUTH_SIGNATURE, 0, sig.sign());
            m = recv(payload);
            if (m[0] == A_AUTH && m[1] == AUTH_TOKEN) {
                String pub = Base64.encodeToString(publicKeyBlob(), Base64.NO_WRAP) + " killall@firestick";
                send(A_AUTH, AUTH_RSAPUBLICKEY, 0, pub.getBytes("UTF-8"));
                m = recv(payload);
            }
        }
        if (m[0] != A_CNXN) throw new Exception("connect failed: " + Integer.toHexString(m[0]));
        Log.i(TAG, "adb connected");
    }

    public String shell(String command) throws Exception {
        send(A_OPEN, 1, 0, ("shell:" + command).getBytes("UTF-8"));
        byte[] payload = new byte[262144];
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + 90000;
        while (System.currentTimeMillis() < deadline) {
            int[] m = recv(payload);
            if (m[0] == A_OKAY) {
                remoteId = m[1];
            } else if (m[0] == A_WRTE) {
                result.write(payload, 0, m[3]);
                send(A_OKAY, 1, remoteId, null);
            } else if (m[0] == A_CLSE) {
                send(A_CLSE, 1, remoteId, null);
                break;
            }
        }
        return result.toString("UTF-8");
    }

    public void close() {
        try { if (sock != null) sock.close(); } catch (Exception ignored) {}
    }

    public static boolean startShizuku(Context ctx) {
        AdbClient c = null;
        try {
            c = new AdbClient(ctx);
            c.connect("127.0.0.1", 5555);
            String cmd = "d=$(dirname $(pm path moe.shizuku.privileged.api | cut -d: -f2 | tr -d '\\r'));"
                    + " $d/lib/arm/libshizuku.so";
            String out = c.shell(cmd);
            Log.i(TAG, "startShizuku out=" + out);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "startShizuku failed", t);
            return false;
        } finally {
            if (c != null) c.close();
        }
    }
}
