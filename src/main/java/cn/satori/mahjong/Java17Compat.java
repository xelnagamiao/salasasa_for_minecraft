package cn.satori.mahjong;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/** Java 17 drop-in helpers for Math.clamp and SequencedCollection methods (added in Java 21). */
public final class Java17Compat {
    private Java17Compat() {}

    public static int clamp(long value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return (int) value;
    }

    public static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    public static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    public static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    public static int ceilDiv(int x, int y) {
        int r = x / y;
        if ((x ^ y) >= 0 && (r * y != x)) r++;
        return r;
    }

    public static long ceilDiv(long x, long y) {
        long r = x / y;
        if ((x ^ y) >= 0 && (r * y != x)) r++;
        return r;
    }

    public static <T> T first(List<T> list) {
        return list.get(0);
    }

    public static <T> T first(Deque<T> deque) {
        return deque.getFirst();
    }

    public static <T> T last(List<T> list) {
        return list.get(list.size() - 1);
    }

    public static <T> T last(Deque<T> deque) {
        return deque.getLast();
    }

    public static <T> T removeFirst(List<T> list) {
        return list.remove(0);
    }

    public static <T> T removeFirst(Deque<T> deque) {
        return deque.removeFirst();
    }

    public static <T> T removeLast(List<T> list) {
        return list.remove(list.size() - 1);
    }

    public static <T> T removeLast(Deque<T> deque) {
        return deque.removeLast();
    }

    public static <T> List<T> reversed(List<T> list) {
        List<T> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }

    public static <T> Comparator<T> reversed(Comparator<T> comparator) {
        return comparator.reversed();
    }
}
