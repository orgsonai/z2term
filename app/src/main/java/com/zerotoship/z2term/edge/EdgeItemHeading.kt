package com.zerotoship.z2term.edge

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * One item's line on the Layout page: [lead] (icon, name and kind) and [controls] (edit, delete,
 * order and row). The controls stand beside the name while the name keeps room to be read; when
 * their labels are too long for that (some languages), they move to a line of their own under it.
 * Side by side at any width would squeeze the name column to nothing, and its text would then
 * wrap one letter per line and stretch the item to several screens.
 */
@SuppressLint("ViewConstructor")
internal class EdgeItemHeading(context: Context, private val nameRoom: Int) : ViewGroup(context) {
    val lead = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    val controls = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private var stacked = false

    init {
        addView(lead, LayoutParams(-1, -2))
        addView(controls, LayoutParams(-2, -2))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val inner = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        controls.measure(unspecified, unspecified)
        lead.measure(unspecified, unspecified)
        // A short name needs only its own width; a long one is cut, but never below nameRoom.
        stacked = inner - controls.measuredWidth < minOf(lead.measuredWidth, nameRoom)
        val leadWidth = if (stacked) inner else inner - controls.measuredWidth
        lead.measure(MeasureSpec.makeMeasureSpec(leadWidth, MeasureSpec.EXACTLY), unspecified)
        if (stacked) controls.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), unspecified)
        val content = if (stacked) lead.measuredHeight + controls.measuredHeight
            else maxOf(lead.measuredHeight, controls.measuredHeight)
        val height = maxOf(content + paddingTop + paddingBottom, suggestedMinimumHeight)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val inner = width - paddingLeft - paddingRight
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        fun place(child: View, x: Int, y: Int) {
            val left = if (rtl) width - paddingRight - x - child.measuredWidth else paddingLeft + x
            child.layout(left, y, left + child.measuredWidth, y + child.measuredHeight)
        }
        if (stacked) {
            val top = paddingTop + ((height - paddingTop - paddingBottom) -
                lead.measuredHeight - controls.measuredHeight).coerceAtLeast(0) / 2
            place(lead, 0, top)
            // Under the name, at the end of the line, where the buttons stand when they fit beside it.
            place(controls, inner - controls.measuredWidth, top + lead.measuredHeight)
        } else {
            val room = height - paddingTop - paddingBottom
            place(lead, 0, paddingTop + (room - lead.measuredHeight) / 2)
            place(controls, inner - controls.measuredWidth, paddingTop + (room - controls.measuredHeight) / 2)
        }
    }
}
