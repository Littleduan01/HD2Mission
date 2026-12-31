package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.launch.SurveyGrid;

import java.io.ByteArrayOutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Pure-JDK bounded compression for the launch survey grid payload.
 * Wire layout: one flag byte (0 = raw, 1 = deflate) followed by the body.
 */
public final class GridCompression {
    public static final int MAX_RAW = SurveyGrid.LIMIT;
    public static final int MAX_WIRE = MAX_RAW + (MAX_RAW >>> 12) + (MAX_RAW >>> 14) + 64;
    private static final int RAW = 0, DEFLATE = 1;

    private GridCompression() {}

    public static byte[] compress(byte[] raw) {
        if (raw == null || raw.length == 0 || raw.length > MAX_RAW)
            throw new IllegalArgumentException("invalid survey grid size: " + (raw == null ? -1 : raw.length));
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(raw.length, 65536));
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try {
            deflater.setInput(raw);
            deflater.finish();
            byte[] buf = new byte[8192];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                out.write(buf, 0, n);
            }
        } finally {
            deflater.end();
        }
        if (out.size() + 1 >= raw.length + 1 || out.size() > MAX_WIRE - 1) {
            byte[] wire = new byte[raw.length + 1];
            wire[0] = RAW;
            System.arraycopy(raw, 0, wire, 1, raw.length);
            return wire;
        }
        byte[] body = out.toByteArray();
        byte[] wire = new byte[body.length + 1];
        wire[0] = DEFLATE;
        System.arraycopy(body, 0, wire, 1, body.length);
        return wire;
    }

    public static byte[] decompress(byte[] wire) {
        if (wire == null || wire.length < 2 || wire.length > MAX_WIRE)
            throw new IllegalArgumentException("invalid grid wire size: " + (wire == null ? -1 : wire.length));
        int flag = wire[0] & 0xFF;
        int bodyLen = wire.length - 1;
        if (flag == RAW) {
            if (bodyLen > MAX_RAW) throw new IllegalArgumentException("raw grid exceeds limit: " + bodyLen);
            byte[] out = new byte[bodyLen];
            System.arraycopy(wire, 1, out, 0, bodyLen);
            return out;
        }
        if (flag != DEFLATE) throw new IllegalArgumentException("unknown grid compression flag: " + flag);
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(wire, 1, bodyLen);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(MAX_RAW, Math.max(8192, bodyLen * 4)));
            byte[] buf = new byte[8192];
            int total = 0;
            while (!inflater.finished()) {
                int n;
                try {
                    n = inflater.inflate(buf);
                } catch (DataFormatException e) {
                    throw new IllegalArgumentException("corrupt deflate grid stream", e);
                }
                if (n == 0)
                    throw new IllegalArgumentException(inflater.needsInput()
                            ? "truncated deflate grid stream" : "stalled deflate grid stream");
                total += n;
                if (total > MAX_RAW) throw new IllegalArgumentException("inflated grid exceeds limit");
                out.write(buf, 0, n);
            }
            if (total == 0) throw new IllegalArgumentException("empty inflated grid");
            return out.toByteArray();
        } finally {
            inflater.end();
        }
    }
}
