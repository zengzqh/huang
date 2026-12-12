package org.aurumblade.offline;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 离线内测：自定义武器 / 词条 / 数值面板。仅内测版出现。 */
final class ForgeDialog {
    private ForgeDialog() {}

    static void show(final Context context, final Engine game) {
        final int weapons = game.weaponCount();
        final String[] names = new String[weapons];
        for (int i = 0; i < weapons; ++i) names[i] = "武器 ID " + (i + 1);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (14 * context.getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);

        final TextView title = new TextView(context);
        title.setGravity(Gravity.START);
        title.setText("自定义武器（测试用）\n选择武器并填写四维与词条数值");
        column.addView(title);

        final EditText value = new EditText(context);
        value.setHint("四维与词条数值 (1-32000)");
        value.setText("300");
        column.addView(value);

        final EditText option = new EditText(context);
        option.setHint("词条编号 (0-27)");
        option.setText("6");
        column.addView(option);

        final TextView hint = new TextView(context);
        hint.setText("词条编号对应：0 最大HP 1 最大MP 2 最小攻击 3 最大攻击 4 防御"
                + " 5~8 属性伤害 13 格挡 14 暴击率 15 暴击伤害 20 金钱 21 经验 24 魔法增幅 25 速度 27 追加伤害");
        column.addView(hint);

        final TextView count = new TextView(context);
        count.setText("武器 " + names[0]);
        column.addView(count);

        final int[] chosen = {0};
        Button next = new Button(context);
        next.setText("下一把武器");
        next.setOnClickListener(v -> {
            chosen[0] = (chosen[0] + 1) % names.length;
            count.setText("武器 " + names[chosen[0]]);
        });
        column.addView(next);

        Button add = new Button(context);
        add.setText("放入背包");
        column.addView(add);

        Button reforge = new Button(context);
        reforge.setText("背包全部改为该数值");
        column.addView(reforge);

        ScrollView scroll = new ScrollView(context);
        scroll.addView(column);
        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("内测工坊").setView(scroll).setNegativeButton("关闭", null).create();

        add.setOnClickListener(v -> {
            game.forge(chosen[0], number(value, 300, 1, 32000), number(option, 6, 0, 27), false);
            dialog.dismiss();
        });
        reforge.setOnClickListener(v -> {
            game.forge(chosen[0], number(value, 300, 1, 32000), number(option, 6, 0, 27), true);
            dialog.dismiss();
        });
        dialog.show();
    }

    private static int number(EditText field, int fallback, int min, int max) {
        try {
            int v = Integer.parseInt(field.getText().toString().trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
