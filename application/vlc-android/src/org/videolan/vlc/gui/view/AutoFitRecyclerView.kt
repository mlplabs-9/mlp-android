package org.videolan.vlc.gui.view

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class AutoFitRecyclerView : RecyclerView {

    private var gridLayoutManager: GridLayoutManager? = null
    var columnWidth = -1
    private var spanCount = -1

    constructor(context: Context) : super(context) {
        init(context, null)
    }

    constructor(context: Context, attrs: AttributeSet) : super(context, attrs) {
        init(context, attrs)
    }

    constructor(context: Context, attrs: AttributeSet, defStyle: Int) : super(context, attrs, defStyle) {
        init(context, attrs)
    }

    private fun init(context: Context, attrs: AttributeSet?) {
        if (attrs != null) {
            val attrsArray = intArrayOf(android.R.attr.columnWidth)
            val array = context.obtainStyledAttributes(attrs, attrsArray)
            columnWidth = array.getDimensionPixelSize(0, -1)
            array.recycle()
        }

        gridLayoutManager = GridLayoutManager(getContext(), 1)
        layoutManager = gridLayoutManager
    }

    private fun computeVideoColumns(widthPx: Int): Int {
        val availDp = widthPx / resources.displayMetrics.density
        return when {
            availDp >= 1050f -> 4
            availDp >= 680f -> 3
            else -> 2
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        if (spanCount == -1 && measuredWidth > 0) {
            val cols = computeVideoColumns(measuredWidth)
            if (gridLayoutManager!!.spanCount != cols) {
                gridLayoutManager!!.spanCount = cols
            }
        } else if (spanCount > 0) {
            if (gridLayoutManager!!.spanCount != spanCount) {
                gridLayoutManager!!.spanCount = spanCount
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw && w > 0 && spanCount == -1) {
            val cols = computeVideoColumns(w)
            if (gridLayoutManager!!.spanCount != cols) {
                gridLayoutManager!!.spanCount = cols
            }
            post {
                invalidateItemDecorations()
                requestLayout()
            }
        }
    }

    fun getPerfectColumnWidth(columnWidth: Int, margin: Int): Int {
        val availWidth = (if (measuredWidth > 0) measuredWidth else resources.displayMetrics.widthPixels) - margin
        val cols = computeVideoColumns(availWidth.coerceAtLeast(1))
        return (availWidth / cols).coerceAtLeast(columnWidth)
    }

    fun setNumColumns(spanCount: Int) {
        this.spanCount = spanCount
    }
}
