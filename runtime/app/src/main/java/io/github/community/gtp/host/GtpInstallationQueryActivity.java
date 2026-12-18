// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.host;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.rosan.installer.ui.gtp.GtpHostViewModel;

/** Separate host process: App returns before main-host setup or container initialization. */
public final class GtpInstallationQueryActivity extends Activity {
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    GtpHostViewModel.InstallationQuery model = GtpHostViewModel.forInstallationQuery(this);
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    TextView description = new TextView(this);
    description.setText("安装只读查询\n显式指定非 2 虚拟空间与包名；不启动容器，不读取存档。旧安装没有隔离记录时返回 unknown，不代表未安装。");
    content.addView(description);
    EditText user = new EditText(this);
    user.setHint("虚拟空间 ID（禁止 2）");
    user.setInputType(InputType.TYPE_CLASS_NUMBER);
    user.setContentDescription("virtualUserId");
    content.addView(user);
    EditText pkg = new EditText(this);
    pkg.setHint("packageName");
    pkg.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    pkg.setContentDescription("packageName");
    content.addView(pkg);
    Button query = new Button(this);
    query.setText("只读查询");
    content.addView(query);
    TextView output = new TextView(this);
    output.setTextIsSelectable(true);
    output.setContentDescription("queryResult");
    content.addView(output);
    query.setOnClickListener(view -> output.setText(model.queryInstallation(
        user.getText().toString(), pkg.getText().toString())));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(content);
    setContentView(scroll);
  }
}
