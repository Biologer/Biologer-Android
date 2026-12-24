package org.biologer.biologer.helpers;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import org.biologer.biologer.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Adapter for a Spinner that displays localized wind direction labels
 * while storing the English API codes (N, NE, E, SE, S, SW, W, NW).
 * <p>
 * The first item is an empty option ("—") allowing the user to clear the field.
 */
public class WindDirectionAdapter extends BaseAdapter {

    /** English API codes in compass order. */
    private static final String[] CODES = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** String resource IDs for each localized label, in the same order as CODES. */
    private static final int[] LABEL_RES_IDS = {
            R.string.wind_n,
            R.string.wind_ne,
            R.string.wind_e,
            R.string.wind_se,
            R.string.wind_s,
            R.string.wind_sw,
            R.string.wind_w,
            R.string.wind_nw
    };

    private final Context context;
    private final List<String> displayItems = new ArrayList<>();
    private final List<String> codeItems = new ArrayList<>();

    public WindDirectionAdapter(Context context) {
        this.context = context;
        // Add empty option at the beginning
        displayItems.add(context.getString(R.string.wind_direction_empty));
        codeItems.add("");
        // Add all 8 directions
        for (int i = 0; i < CODES.length; i++) {
            displayItems.add(context.getString(LABEL_RES_IDS[i]));
            codeItems.add(CODES[i]);
        }
    }

    @Override
    public int getCount() {
        return displayItems.size();
    }

    @Override
    public String getItem(int position) {
        return displayItems.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        TextView textView;
        if (convertView == null) {
            textView = new TextView(context);
            textView.setTextSize(18);
            textView.setGravity(android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
            textView.setMaxLines(1);
            textView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            int paddingStart = (int) (8 * context.getResources().getDisplayMetrics().density);
            int paddingV = (int) (4 * context.getResources().getDisplayMetrics().density);
            // No end padding: the spinner already has a 16dp end margin in the
            // layout, so the selected text aligns with the other rows' content.
            textView.setPadding(paddingStart, paddingV, 0, paddingV);
        } else {
            textView = (TextView) convertView;
        }
        textView.setText(displayItems.get(position));
        return textView;
    }

    /**
     * Returns the English API code for the selected position.
     */
    public String getCodeAtPosition(int position) {
        return codeItems.get(position);
    }

    /**
     * Returns the spinner position for a given English API code.
     * Returns 0 (the empty option) if the code is not found.
     */
    public int getPositionForCode(String code) {
        if (code == null || code.isEmpty()) return 0;
        for (int i = 0; i < codeItems.size(); i++) {
            if (codeItems.get(i).equalsIgnoreCase(code)) {
                return i;
            }
        }
        return 0;
    }
}