package org.aurumblade.offline;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 离线内测工坊：可配置武器、防具、药水和材料/道具。 */
final class ForgeDialog {
    private static final String[][] ITEMS = {
            {"训练用的短剑", "血短剑", "兽人之牙", "青铜短剑", "刺客匕首", "贤者之刃",
                    "贯通短刀", "剧毒之刀", "充满怨恨的短剑", "绝望的碎片", "训练用剑"},
            {"旧木盾", "新手长袍", "新手之盔", "冒险家之靴", "破手套"},
            {"下級血药", "中級血药", "上級血药", "下級魔法药", "中級魔法药", "上級魔法药",
                    "下級大血药", "中級大血药", "上級大血药"},
            {"鱼鳞", "香气草叶", "金色果实之种", "纯盐结晶", "生命之玉", "水晶袋",
                    "回城卷轴", "复活石", "自动收集", "强力地下城入场卷"}
    };
    private static final String[] CATEGORIES = {"武器", "防具", "药水", "物品"};
    private ForgeDialog() {}

    static void show(final Context context, final Engine game) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (14 * context.getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(context);
        title.setGravity(Gravity.START);
        title.setText("选择装备或消耗品，设置数值后放入背包。\n防具可强化防御并添加词条；药水/物品可设置数量。");
        column.addView(title);

        final EditText value = new EditText(context);
        value.setHint("装备数值 / 消耗品数量");
        value.setText("300");
        column.addView(value);

        final EditText option = new EditText(context);
        option.setHint("词条编号 (0-27)");
        option.setText("6");
        column.addView(option);

        TextView hint = new TextView(context);
        hint.setText("词条：0 最大HP 1 最大MP 2 最小攻击 3 最大攻击 4 防御"
                + " 5~12 属性伤害/防御 13 格挡 14 暴击率 15 暴击伤害"
                + " 16~19 吸收/回复 20 金钱 21 经验 22 全属性 23 全防御 24 魔法增幅 25 速度 26 技能加速 27 追加伤害"
                + "\n药水和物品不使用词条；数量上限 99。");
        column.addView(hint);

        final int[] selected = {0, 0}; // category, item index
        final TextView selection = new TextView(context);
        column.addView(selection);
        final Button nextCategory = new Button(context);
        nextCategory.setText("切换类别");
        column.addView(nextCategory);
        final Button nextItem = new Button(context);
        nextItem.setText("下一件");
        column.addView(nextItem);
        final Button add = new Button(context);
        add.setText("放入背包");
        column.addView(add);
        final Button reforge = new Button(context);
        reforge.setText("背包内可定制装备全部改为该数值");
        column.addView(reforge);

        Runnable refresh = () -> {
            int category = selected[0];
            int index = selected[1] % ITEMS[category].length;
            selected[1] = index;
            selection.setText(CATEGORIES[category] + "：" + ITEMS[category][index]
                    + "（" + (index + 1) + "/" + ITEMS[category].length + "）");
            reforge.setVisibility(category < 2 ? View.VISIBLE : View.GONE);
            option.setVisibility(category < 2 ? View.VISIBLE : View.GONE);
            value.setHint(category < 2 ? "装备数值 (1-32000)" : "放入数量 (1-99)");
            if (category >= 2) value.setText("10");
            else if (value.getText().toString().equals("10")) value.setText("300");
        };
        nextCategory.setOnClickListener(v -> {
            selected[0] = (selected[0] + 1) % CATEGORIES.length;
            selected[1] = 0;
            refresh.run();
        });
        nextItem.setOnClickListener(v -> {
            selected[1] = (selected[1] + 1) % ITEMS[selected[0]].length;
            refresh.run();
        });

        ScrollView scroll = new ScrollView(context);
        scroll.addView(column);
        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle("内测工坊").setView(scroll).setNegativeButton("关闭", null).create();
        refresh.run();
        add.setOnClickListener(v -> {
            int category = selected[0];
            int max = category < 2 ? 32000 : 99;
            int fallback = category < 2 ? 300 : 10;
            game.forge(category, selected[1], number(value, fallback, 1, max),
                    number(option, 6, 0, 27), false);
            dialog.dismiss();
        });
        reforge.setOnClickListener(v -> {
            game.forge(selected[0], selected[1], number(value, 300, 1, 32000),
                    number(option, 6, 0, 27), true);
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
