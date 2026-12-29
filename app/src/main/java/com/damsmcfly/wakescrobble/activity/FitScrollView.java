// Copyright (c) 2026 damsmcfly. MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

// On a small screen, the heights and vertical margins inside are reduced, as little as needed, to show everything.
// Scrolls if that is not enough. Text keeps its size, except where it adapts to its height.
public final class FitScrollView extends ScrollView {
  // Smaller buttons would be hard to tap
  private static final float MIN_SCALE = 0.7f;
  private static final float STEP = 0.05f;
  // Height (0 if it isn't fixed), top and bottom margins, as in the layout file
  private final Map<View, int[]> sizes = new LinkedHashMap<>();

  public FitScrollView(@NonNull Context context, @Nullable AttributeSet attributes) {
    super(context, attributes);
  }

  @Override
  protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
    if ((getChildCount() > 0) && (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED)) {
      final View content = getChildAt(0);
      if (sizes.isEmpty()) {
        addSizes(content);
      }
      final int width = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY);
      final int available = MeasureSpec.getSize(heightMeasureSpec);
      float scale = 1f;
      do {
        setScale(scale);
        content.measure(width, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        scale -= STEP;
      } while ((content.getMeasuredHeight() > available) && (scale > MIN_SCALE - STEP / 2));
    }
    super.onMeasure(widthMeasureSpec, heightMeasureSpec);
  }

  private void addSizes(@NonNull View view) {
    if (view instanceof ViewGroup) {
      final ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        final View child = group.getChildAt(i);
        if (child.getLayoutParams() instanceof MarginLayoutParams) {
          final MarginLayoutParams params = (MarginLayoutParams) child.getLayoutParams();
          sizes.put(child, new int[]{Math.max(0, params.height), params.topMargin, params.bottomMargin});
        }
        addSizes(child);
      }
    }
  }

  // Without asking for another layout: this is during one
  private void setScale(float scale) {
    sizes.forEach((view, size) -> {
      final MarginLayoutParams params = (MarginLayoutParams) view.getLayoutParams();
      if (size[0] > 0) {
        params.height = Math.round(size[0] * scale);
      }
      params.topMargin = Math.round(size[1] * scale);
      params.bottomMargin = Math.round(size[2] * scale);
      view.forceLayout();
    });
    getChildAt(0).forceLayout();
  }
}
