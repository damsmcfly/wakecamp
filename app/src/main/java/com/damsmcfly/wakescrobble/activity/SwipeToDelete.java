// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp), 2026 damsmcfly (radioscrobble). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.activity;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.damsmcfly.wakescrobble.R;

import java.util.function.IntConsumer;

// Right swipe deletes a row; red background and bin icon while swiping. Rows may also be dragged to another place.
final class SwipeToDelete extends ItemTouchHelper.SimpleCallback {
  private final Paint paint = new Paint();
  private final Drawable bin;
  @NonNull
  private final IntConsumer onDelete;
  // Null if the rows can't be moved
  @Nullable
  private final Reorder reorder;

  private SwipeToDelete(@NonNull RecyclerView recyclerView, @NonNull IntConsumer onDelete, @Nullable Reorder reorder) {
    super((reorder == null) ? 0 : (ItemTouchHelper.UP | ItemTouchHelper.DOWN), ItemTouchHelper.RIGHT);
    this.reorder = reorder;
    this.onDelete = onDelete;
    bin = recyclerView.getContext().getDrawable(R.drawable.ic_delete_white_24dp);
    paint.setColor(0xFFC62828);
  }

  // Called with the position of the row, which must then be removed
  static void attach(@NonNull RecyclerView recyclerView, @NonNull IntConsumer onDelete) {
    attach(recyclerView, onDelete, null);
  }

  // Rows are dragged after a long press, or by the returned helper
  @NonNull
  static ItemTouchHelper attach(@NonNull RecyclerView recyclerView, @NonNull IntConsumer onDelete, @Nullable Reorder reorder) {
    final ItemTouchHelper helper = new ItemTouchHelper(new SwipeToDelete(recyclerView, onDelete, reorder));
    helper.attachToRecyclerView(recyclerView);
    return helper;
  }

  @Override
  public boolean isLongPressDragEnabled() {
    return reorder != null;
  }

  @Override
  public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder, @NonNull RecyclerView.ViewHolder target) {
    final int from = viewHolder.getBindingAdapterPosition();
    final int to = target.getBindingAdapterPosition();
    if ((reorder == null) || (from == RecyclerView.NO_POSITION) || (to == RecyclerView.NO_POSITION)) {
      return false;
    }
    reorder.onMove(from, to);
    return true;
  }

  @Override
  public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
    super.onSelectedChanged(viewHolder, actionState);
    if ((reorder != null) && (viewHolder != null) && (actionState == ItemTouchHelper.ACTION_STATE_DRAG)) {
      reorder.onStart(viewHolder.getBindingAdapterPosition());
    }
  }

  // Dropped, or swiped
  @Override
  public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
    super.clearView(recyclerView, viewHolder);
    if (reorder != null) {
      reorder.onEnd();
    }
  }

  @Override
  public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
    final int position = viewHolder.getBindingAdapterPosition();
    if (position != RecyclerView.NO_POSITION) {
      onDelete.accept(position);
    }
  }

  @Override
  public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder,
                          float dX, float dY, int actionState, boolean isCurrentlyActive) {
    if (dX > 0) {
      final View row = viewHolder.itemView;
      canvas.drawRect(row.getLeft(), row.getTop(), row.getLeft() + dX, row.getBottom(), paint);
      final int size = bin.getIntrinsicWidth();
      final int margin = Math.round(20 * row.getResources().getDisplayMetrics().density);
      final int top = row.getTop() + (row.getHeight() - size) / 2;
      final int left = row.getLeft() + margin;
      // Shown once the row has moved enough to uncover it
      if (dX > margin + size) {
        bin.setBounds(left, top, left + size, top + size);
        bin.draw(canvas);
      }
    }
    super.onChildDraw(canvas, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
  }

  interface Reorder {
    void onStart(int position);

    // Row over another one, whose place it takes
    void onMove(int from, int to);

    // Also called after a swipe
    void onEnd();
  }
}
