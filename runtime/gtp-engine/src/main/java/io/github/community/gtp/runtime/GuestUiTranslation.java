package io.github.community.gtp.runtime;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.SpannedString;
import android.text.method.PasswordTransformationMethod;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ScaleXSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.Log;
import android.util.Patterns;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.TextView;
import io.github.community.gtp.translation.TranslationRule;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Guest-only, reversible UI overlay. The caller owns identity verification and lifecycle wiring. */
public final class GuestUiTranslation {
  /** Supplies static assets packaged in the GTP host APK (e.g. {@code translation/guest-ui.js}). */
  @FunctionalInterface
  public interface HostAssetProvider {
    InputStream open(String assetPath) throws Exception;
  }

  private static final String TAG = "GtpGuestUi";
  private static final String KEY = "__gtpGuestUiTranslation_v1";
  private static final long SCAN_DELAY_MS = 250;
  private static final long WEB_POLL_MS = 1500;
  private static final Pattern DOT_PATH = Pattern.compile("(?i)(?:^|/)(?:\\.|%2e){1,2}(?:/|$)");
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final WeakHashMap<TextView, NativeEdit> NATIVE_EDITS = new WeakHashMap<>();
  private static final WeakHashMap<TextView, Boolean> SPAN_SKIPS = new WeakHashMap<>();
  private static final WeakHashMap<WebView, WebState> WEB_VIEWS = new WeakHashMap<>();
  private static WeakReference<Activity> resumed = new WeakReference<>(null);
  private static WeakReference<View> root = new WeakReference<>(null);
  private static WeakReference<ViewTreeObserver> tree = new WeakReference<>(null);
  private static Map<String, String> androidDictionary = Collections.emptyMap();
  private static String webDictionary;
  private static Map<String, WebImageAssets.Artwork> webArtwork = Collections.emptyMap();
  private static List<WebOrigin> webOrigins = Collections.emptyList();
  private static String webGate = "false";
  private static String token;
  private static String probeScript;
  private static String installScript;
  private static String cleanupScript;
  private static boolean running;
  private static boolean attached;
  private static boolean scanPending;
  private static int generation;
  private static final ViewTreeObserver.OnGlobalLayoutListener LAYOUT =
      GuestUiTranslation::scheduleScan;
  private static final Runnable SCAN = () -> {
    scanPending = false;
    if (attached) scan();
  };
  private static final Runnable POLL = new Runnable() {
    @Override public void run() {
      if (!attached) return;
      Activity activity = resumed.get();
      if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
        detach();
        return;
      }
      View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
      if (decor != root.get()) {
        detach();
        attach();
        return;
      }
      for (Map.Entry<WebView, WebState> entry : new ArrayList<>(WEB_VIEWS.entrySet())) {
        WebView web = entry.getKey();
        if (web != null) checkWeb(web, entry.getValue());
      }
      MAIN.postDelayed(this, WEB_POLL_MS);
    }
  };

  private GuestUiTranslation() {}

  static void start(TranslationPackRules pack, HostAssetProvider assetProvider) throws Exception {
    final Map<String, String> nativeMap = dictionary(pack.rules());
    final Map<String, String> webMap = dictionary(pack.webRules());
    final Map<String, WebImageAssets.Artwork> artwork = pack.webArtwork();
    final List<WebOrigin> origins = origins(pack.webOrigins());
    final String templates = pack.webTemplates();
    final boolean hasWeb = !origins.isEmpty()
        && (!webMap.isEmpty() || !artwork.isEmpty() || new JSONArray(templates).length() != 0);
    final String source = hasWeb ? loadWebScript(assetProvider) : null;
    onMain(() -> {
      detach();
      androidDictionary = nativeMap;
      webDictionary = hasWeb ? json(new JSONObject(webMap).toString()) : null;
      webArtwork = artwork;
      webOrigins = origins;
      webGate = gate(origins);
      token = UUID.randomUUID().toString();
      cleanupScript = cleanup(token);
      probeScript = webDictionary == null ? null : probe(token);
      installScript = hasWeb ? installer(token, webDictionary, pack.webImages(), templates, source) : null;
      running = !nativeMap.isEmpty() || webDictionary != null;
      attach();
    });
  }

  static void onActivityResumed(Activity activity) {
    final WeakReference<Activity> reference = new WeakReference<>(activity);
    onMain(() -> {
      Activity current = reference.get();
      if (current == null) return;
      if (current != resumed.get()) detach();
      resumed = reference;
      attach();
    });
  }

  static void onActivityPaused(Activity activity) {
    final WeakReference<Activity> reference = new WeakReference<>(activity);
    onMain(() -> {
      if (resumed.get() == reference.get()) {
        detach();
        resumed.clear();
      }
    });
  }

  static void stop() {
    onMain(() -> {
      detach();
      running = false;
      androidDictionary = Collections.emptyMap();
      webDictionary = null;
      webArtwork = Collections.emptyMap();
      webOrigins = Collections.emptyList();
      webGate = "false";
      probeScript = null;
      installScript = null;
      cleanupScript = null;
      token = null;
      // Keep only the weak resumed identity: a later start need not wait for another resume.
    });
  }

  private static void onMain(Runnable action) {
    if (Looper.myLooper() == Looper.getMainLooper()) action.run();
    else MAIN.post(action);
  }

  private static Map<String, String> dictionary(List<TranslationRule> rules) {
    Map<String, TranslationRule> winners = new HashMap<>();
    if (rules != null) {
      for (TranslationRule rule : rules) {
        if (rule == null) continue;
        TranslationRule old = winners.get(rule.source());
        if (old == null || rule.priority() > old.priority()) winners.put(rule.source(), rule);
      }
    }
    Map<String, String> result = new HashMap<>();
    for (TranslationRule rule : winners.values()) {
      if (!rule.source().equals(rule.target())) result.put(rule.source(), rule.target());
    }
    return result;
  }

  private static void attach() {
    if (!running || attached) return;
    Activity activity = resumed.get();
    if (activity == null || activity.isFinishing() || activity.isDestroyed()
        || activity.getWindow() == null) return;
    View decor = activity.getWindow().getDecorView();
    root = new WeakReference<>(decor);
    ViewTreeObserver observer = decor.getViewTreeObserver();
    if (observer.isAlive()) {
      observer.addOnGlobalLayoutListener(LAYOUT);
      tree = new WeakReference<>(observer);
    }
    attached = true;
    scheduleScan();
    // This timer only inspects known WebViews and the root identity, never the full hierarchy.
    MAIN.postDelayed(POLL, WEB_POLL_MS);
  }

  private static void detach() {
    generation++;
    attached = false;
    MAIN.removeCallbacks(SCAN);
    MAIN.removeCallbacks(POLL);
    scanPending = false;
    ViewTreeObserver observer = tree.get();
    if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(LAYOUT);
    View decor = root.get();
    if (decor != null && decor.getViewTreeObserver() != observer
        && decor.getViewTreeObserver().isAlive()) {
      decor.getViewTreeObserver().removeOnGlobalLayoutListener(LAYOUT);
    }
    tree.clear();
    root.clear();
    for (Map.Entry<TextView, NativeEdit> entry : NATIVE_EDITS.entrySet()) {
      TextView view = entry.getKey();
      NativeEdit edit = entry.getValue();
      // Do not overwrite a newer value or spans supplied by the game.
      if (view != null && view.getText() == edit.applied) view.setText(edit.original);
    }
    NATIVE_EDITS.clear();
    SPAN_SKIPS.clear();
    for (WebView web : new ArrayList<>(WEB_VIEWS.keySet())) cleanWeb(web);
    WEB_VIEWS.clear();
  }

  private static void scheduleScan() {
    if (!attached || scanPending) return;
    scanPending = true;
    MAIN.postDelayed(SCAN, SCAN_DELAY_MS);
  }

  private static void scan() {
    View decor = root.get();
    if (decor == null) {
      detach();
      return;
    }
    for (WebState state : WEB_VIEWS.values()) state.seen = false;
    ArrayDeque<View> pending = new ArrayDeque<>();
    pending.add(decor);
    while (!pending.isEmpty()) {
      View view = pending.removeFirst();
      if (view instanceof WebView) {
        if (webDictionary != null) {
          WebView web = (WebView) view;
          WebState state = WEB_VIEWS.get(web);
          if (state == null) {
            state = new WebState();
            WEB_VIEWS.put(web, state);
          }
          state.seen = true;
          checkWeb(web, state);
        }
        continue; // WebView internals are not Android label surfaces.
      }
      if (!androidDictionary.isEmpty() && view instanceof TextView) translate((TextView) view);
      if (view instanceof ViewGroup) {
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) pending.addLast(group.getChildAt(i));
      }
    }
    for (Map.Entry<WebView, WebState> entry : new ArrayList<>(WEB_VIEWS.entrySet())) {
      if (!entry.getValue().seen) {
        cleanWeb(entry.getKey());
        WEB_VIEWS.remove(entry.getKey());
      }
    }
  }

  private static void translate(TextView view) {
    if (view instanceof EditText || view.getKeyListener() != null
        || view.getTransformationMethod() instanceof PasswordTransformationMethod) return;
    CharSequence original = view.getText();
    if (original == null || original instanceof Editable) return;
    NativeEdit previous = NATIVE_EDITS.get(view);
    if (previous != null) {
      if (original == previous.applied) return;
      NATIVE_EDITS.remove(view);
    }
    String source = original.toString();
    String target = androidDictionary.get(source);
    if (target == null || Patterns.WEB_URL.matcher(source).matches()
        || source.matches("(?is)^[a-z][a-z0-9+.-]*:.*")) return;
    CharSequence replacement = target;
    if (original instanceof Spanned) {
      Spanned spans = (Spanned) original;
      Object[] objects = spans.getSpans(0, spans.length(), Object.class);
      for (Object span : objects) {
        if (spans.getSpanStart(span) != 0 || spans.getSpanEnd(span) != spans.length()
            || !safeStyle(span)) {
          if (!SPAN_SKIPS.containsKey(view)) {
            SPAN_SKIPS.put(view, Boolean.TRUE);
            Log.w(TAG, "event=ANDROID_TEXT_SKIPPED reason=complex-span");
          }
          return;
        }
      }
      SpannableString styled = new SpannableString(target);
      for (Object span : objects) styled.setSpan(span, 0, target.length(), spans.getSpanFlags(span));
      replacement = styled;
      original = new SpannedString(original);
    }
    view.setText(replacement);
    NATIVE_EDITS.put(view, new NativeEdit(original, view.getText()));
  }

  private static boolean safeStyle(Object span) {
    // Exact classes only: custom subclasses may embed offsets, callbacks or private state.
    Class<?> type = span.getClass();
    return type == StyleSpan.class || type == ForegroundColorSpan.class
        || type == BackgroundColorSpan.class || type == TypefaceSpan.class
        || type == AbsoluteSizeSpan.class || type == RelativeSizeSpan.class
        || type == ScaleXSpan.class || type == UnderlineSpan.class
        || type == StrikethroughSpan.class || type == SuperscriptSpan.class
        || type == SubscriptSpan.class;
  }

  private static boolean allowed(String url) {
    if (url == null) return false;
    try {
      URI uri = new URI(url);
      String path = uri.getRawPath();
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
          || uri.getHost() == null || path == null || DOT_PATH.matcher(path).find()) return false;
      if (path.isEmpty()) path = "/";
      for (int i = 0; i < path.length(); i++) {
        if (path.charAt(i) > 127) {
          path = new URI(uri.toASCIIString()).getRawPath();
          break;
        }
      }
      int port = uri.getPort() == -1 ? 443 : uri.getPort();
      for (WebOrigin origin : webOrigins) {
        if (origin.host.equalsIgnoreCase(uri.getHost()) && origin.port == port
            && path.startsWith(origin.pathPrefix)) return true;
      }
    } catch (URISyntaxException ignored) {
      return false;
    }
    return false;
  }

  private static List<WebOrigin> origins(String json) throws Exception {
    JSONArray rows = new JSONArray(json);
    List<WebOrigin> result = new ArrayList<>(rows.length());
    for (int i = 0; i < rows.length(); i++) result.add(new WebOrigin(rows.getJSONObject(i)));
    return Collections.unmodifiableList(result);
  }

  private static final class WebOrigin {
    final String origin, host, pathPrefix;
    final int port;

    WebOrigin(JSONObject row) throws Exception {
      URI uri = new URI(row.getString("origin"));
      String path = uri.getRawPath();
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
          || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
          || (path != null && !path.isEmpty()) || uri.getPort() == 0 || uri.getPort() > 65535) {
        throw new IllegalArgumentException("网页翻译需要明确的 HTTPS origin");
      }
      host = uri.getHost().toLowerCase(Locale.ROOT);
      port = uri.getPort() == -1 ? 443 : uri.getPort();
      origin = "https://" + host + (port == 443 ? "" : ":" + port);
      pathPrefix = new URI(row.getString("pathPrefix")).toASCIIString();
      URI prefix = new URI(pathPrefix);
      if (!pathPrefix.startsWith("/") || !pathPrefix.equals(prefix.getRawPath())
          || DOT_PATH.matcher(pathPrefix).find()) {
        throw new IllegalArgumentException("网页翻译路径前缀无效");
      }
    }
  }

  private static void checkWeb(WebView web, WebState state) {
    if (!attached || webDictionary == null) return;
    try {
      String url = web.getUrl();
      if (!allowed(url) || !web.getSettings().getJavaScriptEnabled()) {
        if (state.touched) cleanWeb(web);
        state.touched = false;
        state.url = null;
        state.document = null;
        state.attempts = 0;
        state.busy = false;
        state.request++;
        return;
      }
      if (!url.equals(state.url)) {
        state.url = url;
        state.document = null;
        state.attempts = 0;
        state.busy = false;
        state.request++;
      }
      if (state.busy) {
        if (android.os.SystemClock.uptimeMillis() - state.started < 5000) return;
        reportWebFailure(state, "callback-timeout");
      }
      state.started = android.os.SystemClock.uptimeMillis();
      final long request = ++state.request;
      state.busy = true;
      state.touched = true;
      final int epoch = generation;
      final WeakReference<WebView> reference = new WeakReference<>(web);
      web.evaluateJavascript(probeScript, encoded -> {
        WebView current = reference.get();
        if (!valid(current, state, epoch, request)) return;
        state.busy = false;
        String result = decoded(encoded);
        if (result != null && result.startsWith("image:")) {
          try {
            JSONObject wanted = new JSONObject(result.substring(6));
            String nonce = wanted.getString("nonce");
            String imageUrl = wanted.getString("url");
            WebImageAssets.Artwork artwork = webArtwork.get(imageUrl);
            if (!nonce.equals(state.document) || artwork == null) throw new IllegalArgumentException("未知网页图片请求");
            if (!allowed(current.getUrl()) || !state.url.equals(current.getUrl())) return;
            String encodedImage = artwork.encoded();
            state.busy = true;
            deliverWebImage(current, state, epoch, request, nonce, imageUrl, encodedImage, 0);
          } catch (Exception error) {
            state.busy = false;
            reportWebFailure(state, "image-asset");
          }
          return;
        }
        if (result == null || (!"ready".equals(result) && !result.startsWith("missing:"))) {
          reportWebFailure(state, "probe");
          return;
        }
        if ("ready".equals(result)) return;
        String document = result.substring("missing:".length());
        if (!document.equals(state.document)) {
          state.document = document;
          state.attempts = 0;
          state.reported = false;
        }
        if (state.attempts >= 3) return;
        try {
          String currentUrl = current.getUrl();
          if (!allowed(currentUrl) || !currentUrl.equals(state.url)
              || !current.getSettings().getJavaScriptEnabled()) return;
          state.attempts++;
          state.busy = true;
          state.started = android.os.SystemClock.uptimeMillis();
          // Recheck both URL and document nonce before evaluating the dictionary.
          String script = "(function(){var expected=" + quote(currentUrl) + ",nonce="
              + quote(document) + ";" + installScript + "})()";
          current.evaluateJavascript(script, installed -> {
            WebView target = reference.get();
            if (!valid(target, state, epoch, request)) return;
            state.busy = false;
            if (!"installed".equals(decoded(installed))) reportWebFailure(state, "install");
          });
        } catch (RuntimeException error) {
          state.busy = false;
          reportWebFailure(state, "install-exception");
        }
      });
    } catch (RuntimeException error) {
      state.busy = false;
      reportWebFailure(state, "webview-unavailable");
    }
  }

  private static boolean valid(WebView web, WebState state, int epoch, long request) {
    return attached && epoch == generation && request == state.request
        && web != null && WEB_VIEWS.get(web) == state;
  }

  private static void reportWebFailure(WebState state, String reason) {
    if (!state.reported) {
      state.reported = true;
      Log.w(TAG, "event=WEB_TEXT_NOT_INSTALLED reason=" + reason);
    }
  }

  private static void deliverWebImage(WebView web, WebState state, int epoch, long request,
      String nonce, String imageUrl, String data, int offset) {
    if (!valid(web, state, epoch, request) || !nonce.equals(state.document)
        || !allowed(web.getUrl()) || !state.url.equals(web.getUrl())) return;
    int end = Math.min(offset + 192 * 1024, data.length());
    String script = "(function(){var s=window[" + quote(KEY) + "];if(!(" + gate()
        + ")||!s||s.doc!==document||s.token!==" + quote(token) + "||s.nonce!==" + quote(nonce)
        + "||!s.ready||!s.imageChunk)return 'stale';return s.imageChunk(" + quote(imageUrl)
        + "," + offset + "," + data.length() + "," + quote(data.substring(offset, end)) + ");})()";
    state.started = android.os.SystemClock.uptimeMillis();
    WeakReference<WebView> reference = new WeakReference<>(web);
    web.evaluateJavascript(script, encoded -> {
      WebView current = reference.get();
      if (!valid(current, state, epoch, request)) return;
      String status = decoded(encoded);
      if (end < data.length() && "accepted".equals(status)) {
        deliverWebImage(current, state, epoch, request, nonce, imageUrl, data, end);
      } else {
        state.busy = false;
        if (!"loaded".equals(status)) reportWebFailure(state, "image-delivery");
        else Log.i(TAG, "event=WEB_IMAGE_REPLACED asset=" + webArtwork.get(imageUrl).asset);
      }
    });
  }

  private static void cleanWeb(WebView web) {
    if (web == null || cleanupScript == null) return;
    try {
      // No dictionary or site callback is used by cleanup, including after an off-site navigation.
      if (web.getSettings().getJavaScriptEnabled()) web.evaluateJavascript(cleanupScript, null);
      else Log.w(TAG, "event=WEB_TEXT_CLEANUP_SKIPPED reason=javascript-disabled");
    } catch (RuntimeException error) {
      Log.w(TAG, "event=WEB_TEXT_CLEANUP_SKIPPED reason=webview-unavailable");
    }
  }

  private static String decoded(String encoded) {
    if (encoded == null) return null;
    try {
      Object value = new JSONTokener(encoded).nextValue();
      return value instanceof String ? (String) value : null;
    } catch (JSONException error) {
      return null;
    }
  }

  private static String quote(String value) { return json(JSONObject.quote(value)); }

  private static String json(String value) {
    return value.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
  }

  private static String gate() { return webGate; }

  private static String gate(List<WebOrigin> origins) {
    if (origins.isEmpty()) return "false";
    StringBuilder conditions = new StringBuilder();
    for (WebOrigin origin : origins) {
      if (conditions.length() != 0) conditions.append("||");
      conditions.append("(u.origin===").append(quote(origin.origin))
          .append("&&u.pathname.indexOf(").append(quote(origin.pathPrefix)).append(")===0)");
    }
    return "(function(){var u=new URL(location.href);return u.protocol==='https:'"
        + "&&!u.username&&!u.password&&(" + conditions + ");})()";
  }

  private static String probe(String owner) {
    return "(function(){try{if(!(" + gate() + "))return 'blocked';var k=" + quote(KEY)
        + ",t=" + quote(owner) + ",s=window[k];"
        + "if(s&&s.kind!=='gtp-ui-v1')return 'collision';"
        + "if(!s||s.doc!==document||s.token!==t){if(s&&s.stop)s.stop();"
        + "s={kind:'gtp-ui-v1',doc:document,token:t,nonce:Date.now()+':'+Math.random(),"
        + "ready:false};window[k]=s;}"
        + "if(s.ready&&s.nextImage){var image=s.nextImage();if(image)return 'image:'+JSON.stringify(image);}"
        + "return s.ready?'ready':'missing:'+s.nonce;}catch(e){return 'failed';}})()";
  }

  private static String cleanup(String owner) {
    return "(function(){try{var k=" + quote(KEY) + ",s=window[k];"
        + "if(s&&s.kind==='gtp-ui-v1'&&s.token===" + quote(owner)
        + "){if(s.stop)s.stop();if(window[k]===s)delete window[k];}}catch(e){}})()";
  }

  /** Static DOM implementation; only JSON-encoded data is embedded into executable source. */
  private static String installer(String owner, String dictionary, String images,
      String templates, String source) {
    return "return (" + source + ")(expected,nonce," + quote(KEY) + "," + quote(owner)
        + ",function(){return " + gate() + ";}," + quote(dictionary) + "," + quote(images)
        + "," + quote(templates) + ");";
  }

  private static String loadWebScript(HostAssetProvider assetProvider) throws Exception {
    try (InputStream input = assetProvider.open("translation/guest-ui.js")) {
      if (input == null) throw new IllegalStateException("缺少网页呈现脚本 translation/guest-ui.js");
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      int count;
      while ((count = input.read(buffer)) != -1) {
        if (output.size() + count > 256 * 1024) throw new IllegalArgumentException("网页呈现脚本过大");
        output.write(buffer, 0, count);
      }
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static final class NativeEdit {
    final CharSequence original;
    final CharSequence applied;
    NativeEdit(CharSequence original, CharSequence applied) {
      this.original = original;
      this.applied = applied;
    }
  }

  private static final class WebState {
    boolean seen;
    boolean busy;
    boolean touched;
    boolean reported;
    String url;
    String document;
    int attempts;
    long request;
    long started;
  }
}
