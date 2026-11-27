package cn.birdlibrary.app;

import org.json.*;
import java.util.*;
import android.graphics.Color;

final class Rules {
    static final String[] FIELDS = {"name","query","tag","ext","url","note","rating","orientation","color","folder","size","days","width","height","duration"};
    static final String[] LABELS = {"名称","关键字","标签","扩展名","来源网址","备注","最低评分","画面方向","颜色","文件夹","最小体积（KB）","最近加入（天）","最小宽度","最小高度","最短时长（秒）"};
    private Rules() {}
    static boolean matches(JSONObject item, JSONArray rules, boolean any) {
        List<JSONObject> conditions = Data.objects(rules);
        if (conditions.isEmpty()) return true;
        for (JSONObject rule : conditions) {
            boolean result = matches(item, rule.optString("field"), rule.optString("value"));
            if (rule.optBoolean("negate")) result = !result;
            if (result == any) return any;
        }
        return !any;
    }
    static boolean matches(JSONObject item, String field, String raw) {
        String value = Data.fold(raw);
        if (value.isEmpty()) return true;
        switch (field) {
            case "name": return Data.fold(item.optString("name")).contains(value);
            case "query":
                String available = Data.fold(item.optString("name") + " " + item.optString("url") + " "
                        + item.optString("annotation") + " " + item.optString("ext") + " "
                        + item.optString("origin") + " " + String.join(" ", Data.list(item, "tags")));
                for (String token : value.split("\\s+")) if (!available.contains(token)) return false;
                return true;
            case "tag":
                for (String tag : Data.list(item, "tags")) if (Data.fold(tag).equals(value)) return true;
                return false;
            case "ext": return Data.fold(item.optString("ext")).equals(value.replaceFirst("^\\.", ""));
            case "url": return Data.fold(item.optString("url")).contains(value);
            case "note": return Data.fold(item.optString("annotation")).contains(value);
            case "rating": return item.optInt("rating") >= number(value);
            case "size": return item.optLong("size") >= number(value) * 1024;
            case "days": return System.currentTimeMillis() - item.optLong("created") <= number(value) * 86400000d;
            case "width": return item.optInt("width") >= number(value);
            case "height": return item.optInt("height") >= number(value);
            case "duration": return item.optLong("duration") >= number(value) * 1000;
            case "folder": return Data.list(item, "folders").contains(raw);
            case "orientation":
                int w = item.optInt("width");
                int h = item.optInt("height");
                return w > 0 && h > 0 && ((w > h && ("横".equals(value) || "横向".equals(value)))
                        || (w < h && ("竖".equals(value) || "纵向".equals(value) || "竖向".equals(value)))
                        || (w == h && ("方".equals(value) || "正方形".equals(value))));
            case "color":
                try {
                    int reference = Color.parseColor(value);
                    for (String palette : Data.list(item, "palette"))
                        if (colourDistance(reference, Color.parseColor(palette)) < 11200) return true;
                } catch (IllegalArgumentException ignored) {}
                return false;
            default: return false;
        }
    }
    static boolean valid(String field, String value) {
        if (value.isEmpty()) return false;
        if (Arrays.asList("rating","size","days","width","height","duration").contains(field)) {
            double n = number(value);
            return n >= 0 && Double.isFinite(n) && (!"rating".equals(field) || n <= 5);
        }
        if ("color".equals(field)) return value.matches("#[\u0030-9a-fA-F]{6}");
        return true;
    }
    private static double number(String value) {
        try { return Double.parseDouble(value); } catch (NumberFormatException error) { return Double.NaN; }
    }
    private static int colourDistance(int a, int b) {
        int r = Color.red(a) - Color.red(b), g = Color.green(a) - Color.green(b), blue = Color.blue(a) - Color.blue(b);
        return r*r + g*g + blue*blue;
    }
}
