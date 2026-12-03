package com.example.invoice.util;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 向量工具类（纯函数 无状态）
 * 1. 余弦相似度计算 查重精排用
 * 2. float[] 与 byte[] 互转 Oracle BLOB 存储向量用 定长每float占4字节
 */
public final class VectorSimilarity {

    private VectorSimilarity() {
    }

    /**
     * 余弦相似度 返回[-1,1]
     * 任一为空或长度不一致返回0（视为不相似）
     */
    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    /** float[] 序列化为 byte[]（小端 每float 4字节）存Oracle BLOB */
    public static byte[] toBytes(float[] vector) {
        if (vector == null) {
            return new byte[0];
        }
        ByteBuffer buf = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buf.putFloat(v);
        }
        return buf.array();
    }

    /** byte[] 反序列化为 float[] */
    public static float[] toFloats(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new float[0];
        }
        int len = bytes.length / 4;
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] result = new float[len];
        for (int i = 0; i < len; i++) {
            result[i] = buf.getFloat();
        }
        return result;
    }
}
