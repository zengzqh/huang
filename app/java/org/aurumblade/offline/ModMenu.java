package org.aurumblade.offline;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Activity-local overlay; no system overlay or storage permission. */
final class ModMenu {
    private final GameActivity activity;
    private final GameActivity.GameView view;
    private boolean uploading;

    ModMenu(GameActivity activity, GameActivity.GameView view) {
        this.activity = activity;
        this.view = view;
    }

    Button button() {
        Button button = new Button(activity);
        button.setText("MOD");
        button.setAlpha(0.75f);
        button.setOnClickListener(v -> new AlertDialog.Builder(activity).setTitle("MOD · 内测工具")
                .setItems(new String[]{"角色数值", "装备与物品工坊", "WebDAV 备份", "WebDAV 还原", activity.lan.active() ? "退出联机" : "局域网联机"}, (dialog, i) -> {
                    if (i == 0) readStats();
                    if (i == 1) ForgeDialog.show(activity, view.game);
                    if (i == 2 || i == 3) transfer(i == 3);
                    if (i == 4) activity.lan.toggle();
                }).show());
        button.setOnTouchListener(new View.OnTouchListener() {
            final int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            float x, y, left, top;
            boolean moving;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x = e.getRawX(); y = e.getRawY();
                        left = v.getX(); top = v.getY();
                        moving = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - x, dy = e.getRawY() - y;
                        if (Math.hypot(dx, dy) > slop) moving = true;
                        if (moving) {
                            View parent = (View) v.getParent();
                            v.setX(Math.max(0, Math.min(left + dx, parent.getWidth() - v.getWidth())));
                            v.setY(Math.max(0, Math.min(top + dy, parent.getHeight() - v.getHeight())));
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!moving) v.performClick();
                        break;
                }
                return true;
            }
        });
        return button;
    }

    private void message(String text) {
        if (!activity.isDestroyed() && !activity.isFinishing())
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void readStats() {
        int[] values = new int[7];
        view.queueEvent(() -> {
            boolean ready = view.game.character(values, false);
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                if (ready) editStats(values);
                else message("请先进入游戏，确保角色存活。");
            });
        });
    }

    private final class Form extends ScrollView {
        final LinearLayout rows = new LinearLayout(activity);
        Form(String hint) {
            super(activity);
            int pad = (int) (18 * getResources().getDisplayMetrics().density);
            rows.setPadding(pad, pad, pad, pad);
            rows.setOrientation(LinearLayout.VERTICAL);
            addView(rows);
            label(hint);
        }
        void label(String text) {
            TextView label = new TextView(activity);
            label.setText(text);
            rows.addView(label);
        }
        EditText field(String title, int type, String value) {
            label(title);
            EditText field = new EditText(activity);
            field.setSingleLine();
            field.setInputType(type);
            field.setText(value);
            rows.addView(field);
            return field;
        }
        AlertDialog showDialog(String title, String action) {
            return new AlertDialog.Builder(activity).setTitle(title).setView(this)
                    .setNegativeButton("取消", null).setPositiveButton(action, null).show();
        }
    }

    private void editStats(int[] values) {
        Form form = new Form("改等级会清空本级经验。应用后请在游戏中 SAVE 保存。");
        String[] names = {"生命 HP", "魔法 MP", "等级", "金币", "技能点"};
        int[] min = {1, 0, 1, 0, 0}, max = {values[5], values[6], 200, 9999999, 9999999};
        EditText[] fields = new EditText[names.length];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = form.field(names[i] + "（" + min[i] + " – " + max[i] + "）",
                    InputType.TYPE_CLASS_NUMBER, Integer.toString(values[i]));
        }
        AlertDialog dialog = form.showDialog("当前角色", "应用");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            for (int i = 0; i < fields.length; i++) {
                try {
                    values[i] = Integer.parseInt(fields[i].getText().toString());
                    if (values[i] < min[i] || values[i] > max[i]) throw new NumberFormatException();
                } catch (NumberFormatException e) {
                    fields[i].requestFocus();
                    fields[i].setError("请输入范围内的整数");
                    return;
                }
            }
            view.queueEvent(() -> {
                boolean ok = view.game.character(values, true);
                activity.runOnUiThread(() -> message(ok ? "数值已应用，请记得保存。" : "角色状态已变化，请重新打开。"));
            });
            dialog.dismiss();
        });
    }

    private void transfer(boolean restore) {
        if (uploading) { message("传输进行中，请稍候。"); return; }
        if (restore && activity.lan.active()) { message("请先退出联机再还原。"); return; }
        Form form = new Form(restore ? "仅从可信目录还原。下载后可选择要覆盖的部分。" : "先在游戏内 SAVE。可单独备份角色或共享数据。密码不保存。");
        EditText directory = form.field("HTTPS WebDAV 目录", InputType.TYPE_CLASS_TEXT |
                InputType.TYPE_TEXT_VARIATION_URI, activity.getPreferences(0).getString("dav", "https://"));
        EditText filename = restore ? form.field("备份文件名（含 .zip）", InputType.TYPE_CLASS_TEXT,
                activity.getPreferences(0).getString("lastZip", "")) : null;
        EditText user = form.field("用户名", InputType.TYPE_CLASS_TEXT, "");
        EditText password = form.field("密码或应用专用密码", InputType.TYPE_CLASS_TEXT |
                InputType.TYPE_TEXT_VARIATION_PASSWORD, "");
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        AlertDialog dialog = form.showDialog(restore ? "WebDAV 还原" : "WebDAV 备份", restore ? "下载并选择" : "选择内容");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String path = directory.getText().toString().trim();
            String login = user.getText().toString().trim(), secret = password.getText().toString();
            String name = restore ? filename.getText().toString().trim() :
                    new SimpleDateFormat("'AurumBlade-'yyyyMMdd-HHmmss'.zip'", Locale.US).format(new Date());
            URL url;
            try { url = WebDav.destination(path, name); }
            catch (IllegalArgumentException | IOException e) {
                message("请输入 HTTPS 目录和有效 ZIP 文件名，不含路径、账号或查询参数");
                return;
            }
            if (login.isEmpty() || login.contains(":")) { user.setError("请填写有效用户名"); return; }
            if (secret.isEmpty()) { password.setError("请填写密码"); return; }
            activity.getPreferences(0).edit().putString("dav", path).apply();
            uploading = true;
            dialog.dismiss();
            Runnable read = () -> {
                try {
                    SaveParts parts = restore ? WebDav.download(url, login, secret) : SaveParts.local(activity.getFilesDir());
                    activity.runOnUiThread(() -> choose(parts, restore, url, login, secret, name));
                } catch (IOException | SecurityException e) {
                    finishTransfer(restore ? "下载失败，请检查目录、文件名、账号和备份格式。" : "读取存档失败。");
                }
            };
            if (restore) {
                message("正在下载备份…");
                new Thread(read, "WebDAV GET").start();
            } else view.queueEvent(read);
        });
    }

    private void choose(SaveParts parts, boolean restore, URL url, String login, String secret, String name) {
        uploading = false;
        if (activity.isDestroyed() || activity.isFinishing()) return;
        int available = parts.available();
        if (available == 0) { message("没有可用数据，请先在游戏内保存。"); return; }
        String[] labels = new String[Integer.bitCount(available)];
        int[] bits = new int[labels.length];
        boolean[] checked = new boolean[labels.length];
        for (int i = 0, n = 0; i < SaveParts.LABELS.length; i++) if ((available & (1 << i)) != 0) {
            labels[n] = SaveParts.LABELS[i];
            bits[n] = 1 << i;
            checked[n++] = !restore;
        }
        AlertDialog select = new AlertDialog.Builder(activity).setTitle(restore ? "选择还原内容" : "选择备份内容")
                .setMultiChoiceItems(labels, checked, (d, i, value) -> checked[i] = value)
                .setNegativeButton("取消", null).setPositiveButton(restore ? "下一步" : "上传", null).show();
        select.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int mask = 0;
            StringBuilder summary = new StringBuilder();
            for (int i = 0; i < checked.length; i++) if (checked[i]) {
                mask |= bits[i];
                summary.append("\n• ").append(labels[i]);
            }
            if (mask == 0) { message("至少选择一项。"); return; }
            select.dismiss();
            final int selected = mask;
            if (restore) {
                new AlertDialog.Builder(activity).setTitle("确认覆盖本地数据？")
                        .setMessage(name + summary + "\n\n还原后将重启游戏，未保存进度会丢失。其他存档位不变。")
                        .setNegativeButton("取消", null).setPositiveButton("覆盖并重启", (d, i) -> {
                            if (activity.lan.active()) { message("请先退出联机。"); return; }
                            uploading = true;
                            view.restore(parts, selected);
                        }).show();
                return;
            }
            uploading = true;
            message("正在上传备份…");
            new Thread(() -> {
                try {
                    int code = WebDav.upload(url, login, secret, parts.pack(selected));
                    if (code == 200 || code == 201 || code == 204) {
                        activity.getPreferences(0).edit().putString("lastZip", name).apply();
                        finishTransfer("上传成功：" + name);
                    } else finishTransfer("上传失败（HTTP " + code + "）");
                } catch (IOException | SecurityException e) { finishTransfer("上传失败，请检查网络和服务器证书。"); }
            }, "WebDAV PUT").start();
        });
    }

    private void finishTransfer(String status) {
        activity.runOnUiThread(() -> { uploading = false; message(status); });
    }
}
