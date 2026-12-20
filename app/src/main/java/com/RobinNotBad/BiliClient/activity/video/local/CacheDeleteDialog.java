package com.RobinNotBad.BiliClient.activity.video.local;

import android.content.Context;
import android.widget.Button;

import androidx.appcompat.app.AlertDialog;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;

final class CacheDeleteDialog {
    interface OnDelete {
        void delete(List<Integer> positions);
    }

    static AlertDialog show(Context context, List<String> titles, int initial, OnDelete onDelete) {
        boolean[] checked = new boolean[titles.size()];
        checked[initial] = true;
        boolean[] submitted = {false};
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.cache_select_to_delete)
                .setMultiChoiceItems(titles.toArray(new String[0]), checked, (choice, position, selected) -> {
                    checked[position] = selected;
                    updateButton(context, (AlertDialog) choice, checked);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.favorite_remove_selected, (choice, which) -> {
                    if (submitted[0]) return;
                    submitted[0] = true;
                    List<Integer> positions = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) positions.add(i);
                    }
                    if (!positions.isEmpty()) onDelete.delete(positions);
                })
                .create();
        dialog.setCanceledOnTouchOutside(true);
        MsgUtil.prepareAlertDialog(dialog);
        dialog.show();
        updateButton(context, dialog, checked);
        return dialog;
    }

    private static void updateButton(Context context, AlertDialog dialog, boolean[] checked) {
        int count = 0;
        for (boolean value : checked) {
            if (value) count++;
        }
        Button delete = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        delete.setText(context.getString(R.string.favorite_remove_selected, count));
        delete.setEnabled(count > 0);
    }
}
