package org.aurumblade.offline;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 离线内测工坊：武器、防具、药水与物品。 */
final class ForgeDialog {
    // Keep in sync with playtest_give() preset ID arrays.
    private static final String[][] ITEMS = {
            {"训练用的短剑", "血短剑", "兽人之牙", "青铜短剑", "水晶刀", "锋刃短刀",
                    "暗之针", "火蛇牙", "贤者之息", "古代击剑", "短弯剑", "钝棍棒",
                    "旧手斧", "生锈双手剑", "重之锤", "生锈的战斗之斧", "槲栎之杖", "练习用魔法杖"},
            {"旧木盾", "新手长袍", "新手之盔", "冒险家之靴", "破手套"},
            {"下級血药", "中級血药", "上級血药", "下級魔法药", "中級魔法药", "上級魔法药",
                    "下級大血药", "中級大血药", "上級大血药"},
            {"鱼鳞", "香气草叶", "金色果实之种", "纯盐结晶", "生命之玉", "水晶袋",
                    "回城卷轴", "复活石", "自动收集", "强力地下城入场卷"}
    };
    private static final String[] CATEGORIES = {"武器", "防具", "药水", "物品"};
    private static final int AFFIX_SLOTS = 6;

    private ForgeDialog() {}

    static void show(final Context context, final Engine game) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (14 * context.getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(context);
        title.setGravity(Gravity.START);
        title.setText("装备可同时附加词条；药水回复量也可自定义。\n原游戏装备数据最多保存 6 条词条。");
        column.addView(title);

        final EditText value = new EditText(context);
        value.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        value.setText("300");
        column.addView(value);

        final EditText quantity = new EditText(context);
        quantity.setInputType(InputType.TYPE_CLASS_NUMBER);
        quantity.setHint("放入数量 (1-99)");
        quantity.setText("10");
        column.addView(quantity);

        TextView hint = new TextView(context);
        hint.setText("词条编号：0 最大HP 1 最大MP 2 最小攻击 3 最大攻击 4 防御"
                + " 5~12 属性伤害/防御 13 格挡 14 暴击率 15 暴击伤害"
                + " 16~19 吸收/回复 20 金钱 21 经验 22 全属性 23 全防御"
                + " 24 魔法增幅 25 速度 26 技能加速 27 追加伤害");
        column.addView(hint);

        final LinearLayout affixFields = new LinearLayout(context);
        affixFields.setOrientation(LinearLayout.VERTICAL);
        final EditText[] affixes = new EditText[AFFIX_SLOTS];
        for (int i = 0; i < AFFIX_SLOTS; ++i) {
            EditText field = new EditText(context);
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            field.setHint("词条槽 " + (i + 1) + " 编号 (0-27)");
            field.setText(Integer.toString(i));
            affixes[i] = field;
            affixFields.addView(field);
        }
        column.addView(affixFields);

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
        reforge.setText("背包内可定制装备全部改为该数值和词条");
        column.addView(reforge);

        Runnable refresh = () -> {
            int category = selected[0];
            selected[1] %= ITEMS[category].length;
            selection.setText(CATEGORIES[category] + "：" + ITEMS[category][selected[1]]
                    + "（" + (selected[1] + 1) + "/" + ITEMS[category].length + "）");
            boolean equipment = category < 2;
            reforge.setVisibility(equipment ? View.VISIBLE : View.GONE);
            affixFields.setVisibility(equipment ? View.VISIBLE : View.GONE);
            quantity.setVisibility(equipment ? View.GONE : View.VISIBLE);
            value.setVisibility(category == 3 ? View.GONE : View.VISIBLE);
            if (category < 2) value.setHint("攻击/防御及每条词条的数值 (1-32767)");
            else if (category == 2) value.setHint("药水回复值 (1-32767)");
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
            int stat = category == 3 ? 0 : number(value, 300, 1, 32767);
            int count = category < 2 ? 1 : number(quantity, 10, 1, 99);
            game.forge(category, selected[1], stat, count, readAffixes(affixes), false);
            dialog.dismiss();
        });
        reforge.setOnClickListener(v -> {
            game.forge(selected[0], selected[1], number(value, 300, 1, 32767), 1,
                    readAffixes(affixes), true);
            dialog.dismiss();
        });
        dialog.show();
    }

    private static int[] readAffixes(EditText[] fields) {
        int[] values = new int[fields.length];
        for (int i = 0; i < fields.length; ++i) values[i] = number(fields[i], i, 0, 27);
        return values;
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
