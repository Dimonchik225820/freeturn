package dev.freeturn.client.ui;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Помощники для edge-to-edge: добавляют системные отступы к уже заданным паддингам view. */
public final class InsetsUtil {
    private InsetsUtil() {
    }

    /** Добавляет нижний системный отступ (навигационная панель, IME) к паддингу списка или скролла. */
    public static void applyBottom(@NonNull View view) {
        final int base = view.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), base + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(view);
    }

    /** Добавляет боковые и нижний отступы к корню без AppBar (например, к полю в диалоге). */
    public static void applySides(@NonNull View view) {
        final int left = view.getPaddingLeft();
        final int right = view.getPaddingRight();
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(left + bars.left, v.getPaddingTop(), right + bars.right, v.getPaddingBottom());
            return insets;
        });
        ViewCompat.requestApplyInsets(view);
    }
}
