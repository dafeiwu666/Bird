package cn.birdlibrary.app;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.*;
import java.util.function.Function;

final class Ordering {
    static List<String> read(SharedPreferences prefs, String key) {
        List<String> names = new ArrayList<>();
        try {
            JSONArray order = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < order.length(); i++) names.add(order.getString(i));
        } catch (JSONException ignored) {}
        return names;
    }
    static <T> void apply(List<T> values, List<String> order, Function<T,String> key) {
        Map<String,Integer> ranks = new HashMap<>();
        for (int i = 0; i < order.size(); i++) ranks.putIfAbsent(order.get(i), i);
        values.sort(Comparator.comparingInt(value -> ranks.getOrDefault(key.apply(value), Integer.MAX_VALUE)));
    }
    static void move(SharedPreferences prefs, String key, Collection<String> shown, String source, String target, boolean after) {
        move(prefs, key, shown, Collections.singleton(source), target, after);
    }
    static void move(SharedPreferences prefs, String key, Collection<String> shown, Collection<String> sources,
                     String target, boolean after) {
        if (sources.contains(target)) return;
        List<String> saved = read(prefs, key);
        List<String> order = new ArrayList<>(new LinkedHashSet<>(shown));
        Set<String> known = new HashSet<>(order);
        for (String entry : saved) if (known.add(entry)) order.add(entry);
        List<String> moving = new ArrayList<>();
        for (String id : order) if (sources.contains(id)) moving.add(id);
        order.removeAll(moving);
        int at = order.indexOf(target);
        order.addAll(at == -1 ? order.size() : at + (after ? 1 : 0), moving);
        prefs.edit().putString(key, new JSONArray(order).toString()).apply();
    }
}
