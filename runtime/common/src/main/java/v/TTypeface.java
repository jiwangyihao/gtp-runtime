package v;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.widget.TextView;
import androidx.annotation.IntDef;
import com.hello.sandbox.common.R;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** User: molikto Date: 12/29/14 Time: 04:23 */
public class TTypeface {
  @IntDef(
      value = {
        THIN,
        LIGHT,
        REGULAR,
        MEDIUM,
        BOLD,
        BLACK,
        CONDENSED_LIGHT,
        CONDENSED_REGULAR,
        CONDENSED_BOLD,
        ARIAL_ROUNDED_BOLD,
        ITALIC,
        DIN_CONDENSED,
        SEMIBOLD_ITALIC,
        AQUM_CLASSIC
      })
  @Retention(RetentionPolicy.SOURCE)
  public @interface ATTypeface {}

  public static final String FAMILY = "sans-serif";

  public static final int THIN = 0;
  public static final int LIGHT = 1;
  public static final int REGULAR = 2;
  public static final int MEDIUM = 3;
  public static final int BOLD = 4;
  public static final int BLACK = 5;
  public static final int CONDENSED_LIGHT = 6;
  public static final int CONDENSED_REGULAR = 7;
  public static final int CONDENSED_BOLD = 8;
  public static final int ARIAL_ROUNDED_BOLD = 9;
  public static final int ITALIC = 10;
  public static final int DIN_CONDENSED = 11;
  public static final int SEMIBOLD_ITALIC = 12;
  public static final int AQUM_CLASSIC = 13;

  private static final Typeface[] TYPEFACES = {
    Typeface.create("sans-serif-thin", Typeface.NORMAL),
    Typeface.create("sans-serif-light", Typeface.NORMAL),
    Typeface.create(FAMILY, Typeface.NORMAL),
    Typeface.create("sans-serif-medium", Typeface.NORMAL),
    Typeface.create(FAMILY, Typeface.BOLD),
    Typeface.create("sans-serif-black", Typeface.NORMAL),
    Typeface.create("sans-serif-condensed-light", Typeface.NORMAL),
    Typeface.create("sans-serif-condensed", Typeface.NORMAL),
    Typeface.create("sans-serif-condensed", Typeface.BOLD),
    Typeface.create(FAMILY, Typeface.BOLD),
    Typeface.create(FAMILY, Typeface.ITALIC),
    Typeface.create("sans-serif-condensed", Typeface.NORMAL),
    Typeface.create(FAMILY, Typeface.BOLD_ITALIC),
    Typeface.create(FAMILY, Typeface.NORMAL)
  };

  public static void init(TextView view, Context context, AttributeSet attrs, int defStyle) {
    if (!view.isInEditMode()) {
      int i = REGULAR;
      TypedArray values = context.obtainStyledAttributes(attrs, R.styleable.VText, defStyle, 0);
      i = values.getInt(R.styleable.VText_typeface, i);
      values.recycle();
      view.setTypeface(typeface(i));
      view.setPaintFlags(view.getPaintFlags() | Paint.SUBPIXEL_TEXT_FLAG);
    }
  }

  public static Typeface typeface(int i) {
    return i >= 0 && i < TYPEFACES.length ? TYPEFACES[i] : TYPEFACES[REGULAR];
  }

  public static void setTextAppearance(TextView view, Context context, int resid) {
    Typeface t = view.getTypeface();
    view.setTypeface(t);
  }
}
