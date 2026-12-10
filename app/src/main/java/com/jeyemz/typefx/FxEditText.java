package com.jeyemz.typefx;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.EditText;

/** Preview field: runs the effect directly, since LSPosed can't scope the module's own app. */
public class FxEditText extends EditText {

    public FxEditText(Context c) {
        super(c);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        boolean saved = TextFx.before(this, canvas);
        super.onDraw(canvas);
        TextFx.after(this, canvas, saved);
    }
}
