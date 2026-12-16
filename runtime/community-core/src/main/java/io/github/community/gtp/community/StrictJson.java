package io.github.community.gtp.community;

import java.math.BigDecimal;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Android 与 JVM 的 org.json 宽松程度不同；线格式必须使用相同的严格 JSON 语法。 */
final class StrictJson {
  private static final int MAX_NUMBER_CHARACTERS = 64;
  private final String input;
  private int position;

  private StrictJson(String input) { this.input = input; }

  static JSONObject parse(String input) throws JSONException {
    StrictJson parser = new StrictJson(input);
    Object value = parser.value(0);
    parser.space();
    if (!(value instanceof JSONObject) || parser.position != input.length()) throw parser.error("要求单一JSON对象");
    return (JSONObject) value;
  }

  private Object value(int depth) throws JSONException {
    if (depth > 128) throw error("JSON嵌套过深");
    space();
    if (position == input.length()) throw error("JSON值缺失");
    char ch = input.charAt(position);
    if (ch == '"') return string();
    if (ch == '{') {
      position++;
      JSONObject result = new JSONObject();
      space();
      if (take('}')) return result;
      do {
        space();
        if (position == input.length() || input.charAt(position) != '"') throw error("对象键必须是字符串");
        String key = string();
        if (result.has(key)) throw error("重复JSON键: " + key);
        space(); require(':');
        result.put(key, value(depth + 1));
        space();
        if (take('}')) return result;
        require(',');
      } while (true);
    }
    if (ch == '[') {
      position++;
      JSONArray result = new JSONArray();
      space();
      if (take(']')) return result;
      do {
        result.put(value(depth + 1));
        space();
        if (take(']')) return result;
        require(',');
      } while (true);
    }
    if (input.startsWith("true", position)) { position += 4; return Boolean.TRUE; }
    if (input.startsWith("false", position)) { position += 5; return Boolean.FALSE; }
    if (input.startsWith("null", position)) { position += 4; return JSONObject.NULL; }
    int start = position;
    take('-');
    if (!take('0')) {
      if (!digit()) throw error("无效JSON值");
      digits(start);
    }
    boolean decimal = false;
    if (take('.')) {
      decimal = true;
      if (!digit()) throw error("小数缺少数字");
      digits(start);
    }
    if (take('e') || take('E')) {
      decimal = true;
      if (!take('+')) take('-');
      if (!digit()) throw error("指数缺少数字");
      digits(start);
    }
    String number = input.substring(start, position);
    try {
      if (!decimal) return Long.valueOf(number);
      return new BigDecimal(number);
    } catch (NumberFormatException invalid) { throw error("数字无效"); }
  }

  private void digits(int start) throws JSONException {
    while (digit()) {
      if (position - start >= MAX_NUMBER_CHARACTERS) throw error("JSON数字长度超限");
      position++;
    }
  }

  private String string() throws JSONException {
    require('"');
    StringBuilder output = new StringBuilder();
    while (position < input.length()) {
      char ch = input.charAt(position++);
      if (ch == '"') {
        String value = output.toString();
        unicode(value);
        return value;
      }
      if (ch < 32) throw error("字符串含未转义控制字符");
      if (ch == '\\') {
        if (position == input.length()) throw error("不完整转义");
        ch = input.charAt(position++);
        switch (ch) {
          case '"': case '\\': case '/': break;
          case 'b': ch = '\b'; break;
          case 'f': ch = '\f'; break;
          case 'n': ch = '\n'; break;
          case 'r': ch = '\r'; break;
          case 't': ch = '\t'; break;
          case 'u':
            if (position > input.length() - 4) throw error("不完整Unicode转义");
            int code = 0;
            for (int i = 0; i < 4; i++) {
              char hex = input.charAt(position++);
              int digit = hex >= '0' && hex <= '9' ? hex - '0'
                  : hex >= 'a' && hex <= 'f' ? hex - 'a' + 10 : hex >= 'A' && hex <= 'F' ? hex - 'A' + 10 : -1;
              if (digit < 0) throw error("Unicode转义无效");
              code = code * 16 + digit;
            }
            ch = (char) code; break;
          default: throw error("未知字符串转义");
        }
      }
      output.append(ch);
    }
    throw error("字符串未结束");
  }

  static void unicode(String value) throws JSONException {
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      if (Character.isHighSurrogate(ch)) {
        if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) throw new JSONException("孤立UTF-16代理项");
      } else if (Character.isLowSurrogate(ch)) throw new JSONException("孤立UTF-16代理项");
    }
  }

  private boolean digit() { return position < input.length() && input.charAt(position) >= '0' && input.charAt(position) <= '9'; }
  private boolean take(char ch) {
    if (position < input.length() && input.charAt(position) == ch) { position++; return true; }
    return false;
  }
  private void require(char ch) throws JSONException { if (!take(ch)) throw error("缺少字符 " + ch); }
  private void space() {
    while (position < input.length()) {
      char ch = input.charAt(position);
      if (ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r') return;
      position++;
    }
  }
  private JSONException error(String message) { return new JSONException(message + "，位置 " + position); }
}
