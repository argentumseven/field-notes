package org.fieldnotes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Field Notes line icons, drawn for this project from simple geometry (24dp
 * grid, 1.8 stroke, round ends) so navigation and menus share one style. The
 * bundled material-icons-core set has no meals, folder, note, book or history
 * glyphs, and mixing its filled shapes with these would look uneven. Nothing
 * is downloaded at runtime. Icon() tints them like any other vector. */
internal object FieldIcons {
    val Calendar = icon("Calendar") { calendarFrame() }
    val CalendarDash = icon("CalendarDash") { calendarFrame(); moveTo(9f, 15f); horizontalLineTo(15f) }
    val Meals = icon("Meals") {
        moveTo(5.5f, 3.5f); verticalLineTo(8.5f); quadTo(5.5f, 11f, 8f, 11f); quadTo(10.5f, 11f, 10.5f, 8.5f); verticalLineTo(3.5f)
        moveTo(8f, 3.5f); verticalLineTo(20.5f)
        moveTo(17.5f, 20.5f); verticalLineTo(3.5f); quadTo(14f, 5.5f, 14f, 10.5f); quadTo(14f, 13.5f, 17.5f, 13.5f)
    }
    val Tasks = icon("Tasks") {
        moveTo(4f, 7f); lineTo(5.8f, 8.8f); lineTo(8.8f, 5.5f); moveTo(12f, 7.5f); horizontalLineTo(20f)
        moveTo(4f, 15.5f); lineTo(5.8f, 17.3f); lineTo(8.8f, 14f); moveTo(12f, 16f); horizontalLineTo(20f)
    }
    val Lists = icon("Lists") {
        for (y in listOf(7f, 12f, 17f)) { circle(5f, y, 0.9f); moveTo(9.5f, y); horizontalLineTo(20f) }
    }
    val Focus = icon("Focus") { circle(12f, 12f, 8.5f); circle(12f, 12f, 4.5f); circle(12f, 12f, 0.6f) }
    val Bell = icon("Bell") {
        moveTo(6.5f, 16.5f); verticalLineTo(11f); quadTo(6.5f, 6f, 12f, 6f); quadTo(17.5f, 6f, 17.5f, 11f); verticalLineTo(16.5f)
        lineTo(19f, 18f); horizontalLineTo(5f); close()
        moveTo(10f, 20.5f); horizontalLineTo(14f); moveTo(12f, 3.8f); verticalLineTo(6f)
    }
    val Folder = icon("Folder") {
        moveTo(3.5f, 7f); quadTo(3.5f, 5f, 5.5f, 5f); horizontalLineTo(9.5f); lineTo(11.5f, 7f); horizontalLineTo(18.5f)
        quadTo(20.5f, 7f, 20.5f, 9f); verticalLineTo(17f); quadTo(20.5f, 19f, 18.5f, 19f); horizontalLineTo(5.5f)
        quadTo(3.5f, 19f, 3.5f, 17f); close()
    }
    val Note = icon("Note") {
        moveTo(14f, 3.5f); horizontalLineTo(6.5f); quadTo(5f, 3.5f, 5f, 5f); verticalLineTo(19f); quadTo(5f, 20.5f, 6.5f, 20.5f)
        horizontalLineTo(17.5f); quadTo(19f, 20.5f, 19f, 19f); verticalLineTo(8.5f); close()
        moveTo(14f, 3.5f); verticalLineTo(8.5f); horizontalLineTo(19f)
        moveTo(8.5f, 13f); horizontalLineTo(15.5f); moveTo(8.5f, 16.5f); horizontalLineTo(13f)
    }
    val Book = icon("Book") {
        moveTo(12f, 6.5f); quadTo(9f, 4.5f, 3.5f, 5f); verticalLineTo(18.5f); quadTo(9f, 18f, 12f, 20f)
        quadTo(15f, 18f, 20.5f, 18.5f); verticalLineTo(5f); quadTo(15f, 4.5f, 12f, 6.5f); close()
        moveTo(12f, 6.5f); verticalLineTo(20f)
    }
    val History = icon("History") {
        moveTo(6.7f, 6.7f); arcTo(7.5f, 7.5f, 0f, true, true, 4.5f, 12f)
        moveTo(3.9f, 6.9f); horizontalLineTo(6.9f); verticalLineTo(3.9f)
        moveTo(12f, 8.5f); verticalLineTo(12f); lineTo(14.5f, 13.5f)
    }
    val Inbox = icon("Inbox") {
        moveTo(4f, 13f); lineTo(6.6f, 5.6f); quadTo(7f, 4.5f, 8.2f, 4.5f); horizontalLineTo(15.8f); quadTo(17f, 4.5f, 17.4f, 5.6f)
        lineTo(20f, 13f); verticalLineTo(18f); quadTo(20f, 19.5f, 18.5f, 19.5f); horizontalLineTo(5.5f); quadTo(4f, 19.5f, 4f, 18f); close()
        moveTo(4f, 13f); horizontalLineTo(8.5f); lineTo(10f, 15.5f); horizontalLineTo(14f); lineTo(15.5f, 13f); horizontalLineTo(20f)
    }
    val Person = icon("Person") { person() }
    val PersonOff = icon("PersonOff") { person(); moveTo(4.5f, 4.5f); lineTo(19.5f, 19.5f) }
    val People = icon("People") {
        circle(9f, 9f, 3f); moveTo(3.5f, 19.5f); quadTo(3.5f, 14.5f, 9f, 14.5f); quadTo(14.5f, 14.5f, 14.5f, 19.5f)
        circle(16.5f, 9.5f, 2.3f); moveTo(16.5f, 14.5f); quadTo(20.5f, 14.8f, 20.5f, 19f)
    }
    val Hourglass = icon("Hourglass") {
        moveTo(7f, 3.5f); horizontalLineTo(17f); moveTo(7f, 20.5f); horizontalLineTo(17f)
        moveTo(8f, 3.5f); verticalLineTo(6f); quadTo(8f, 9f, 12f, 12f); quadTo(16f, 9f, 16f, 6f); verticalLineTo(3.5f)
        moveTo(8f, 20.5f); verticalLineTo(18f); quadTo(8f, 15f, 12f, 12f); quadTo(16f, 15f, 16f, 18f); verticalLineTo(20.5f)
    }
    val CheckCircle = icon("CheckCircle") { circle(12f, 12f, 8.5f); moveTo(8.3f, 12.3f); lineTo(10.8f, 14.8f); lineTo(15.8f, 9.5f) }
    val Check = icon("Check") { moveTo(5.5f, 12.5f); lineTo(10f, 17f); lineTo(18.5f, 7.5f) }
    val Eye = icon("Eye") { eye(); circle(12f, 12f, 2.8f) }
    val EyeOff = icon("EyeOff") { eye(); circle(12f, 12f, 2.8f); moveTo(4.5f, 4.5f); lineTo(19.5f, 19.5f) }
    val ChevronDown = icon("ChevronDown") { moveTo(6.5f, 9.5f); lineTo(12f, 15f); lineTo(17.5f, 9.5f) }
    val ChevronLeft = icon("ChevronLeft") { moveTo(14.5f, 6f); lineTo(8.5f, 12f); lineTo(14.5f, 18f) }
    val ChevronRight = icon("ChevronRight") { moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f) }
    val Sliders = icon("Sliders") {
        moveTo(4f, 7f); horizontalLineTo(13f); moveTo(17f, 7f); horizontalLineTo(20f); circle(15f, 7f, 2f)
        moveTo(4f, 17f); horizontalLineTo(7f); moveTo(11f, 17f); horizontalLineTo(20f); circle(9f, 17f, 2f)
    }
    val Layers = icon("Layers") {
        moveTo(12f, 4f); lineTo(20f, 8.5f); lineTo(12f, 13f); lineTo(4f, 8.5f); close()
        moveTo(4f, 12.5f); lineTo(12f, 17f); lineTo(20f, 12.5f)
    }
    val Plus = icon("Plus") { moveTo(12f, 5f); verticalLineTo(19f); moveTo(5f, 12f); horizontalLineTo(19f) }
    val Pencil = icon("Pencil") {
        moveTo(5f, 19f); lineTo(5.6f, 15.6f); lineTo(15.5f, 5.7f); quadTo(16.5f, 4.7f, 17.5f, 5.7f); lineTo(18.3f, 6.5f)
        quadTo(19.3f, 7.5f, 18.3f, 8.5f); lineTo(8.4f, 18.4f); close(); moveTo(13.5f, 7.7f); lineTo(16.3f, 10.5f)
    }
    val SignOut = icon("SignOut") {
        moveTo(10f, 4.5f); horizontalLineTo(6.5f); quadTo(4.5f, 4.5f, 4.5f, 6.5f); verticalLineTo(17.5f); quadTo(4.5f, 19.5f, 6.5f, 19.5f); horizontalLineTo(10f)
        moveTo(9.5f, 12f); horizontalLineTo(19.5f); moveTo(15.5f, 8f); lineTo(19.5f, 12f); lineTo(15.5f, 16f)
    }

    /** Navigation destinations, shared by the drawer and the bottom bar. */
    fun forView(view: String): ImageVector = when (view) {
        "Calendar" -> Calendar; "Meals" -> Meals; "Tasks" -> Tasks; "Focus" -> Focus; "Later & reminders" -> Bell
        "Lists", "Collections" -> Lists; "Projects" -> Folder; "Notes" -> Note; "Recipes" -> Book; "History" -> History
        "Inbox" -> Inbox; "My tasks" -> Person; "Assignments" -> People; "Unassigned" -> PersonOff
        "Unscheduled" -> CalendarDash; "Waiting" -> Hourglass; "Completed" -> CheckCircle; else -> Lists
    }

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block)
        }.build()
    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy); arcTo(r, r, 0f, true, true, cx + r, cy); arcTo(r, r, 0f, true, true, cx - r, cy); close()
    }
    private fun PathBuilder.calendarFrame() {
        moveTo(6.5f, 5f); horizontalLineTo(17.5f); quadTo(20f, 5f, 20f, 7.5f); verticalLineTo(17.5f); quadTo(20f, 20f, 17.5f, 20f)
        horizontalLineTo(6.5f); quadTo(4f, 20f, 4f, 17.5f); verticalLineTo(7.5f); quadTo(4f, 5f, 6.5f, 5f); close()
        moveTo(4f, 10f); horizontalLineTo(20f); moveTo(8.5f, 3.5f); verticalLineTo(6.5f); moveTo(15.5f, 3.5f); verticalLineTo(6.5f)
    }
    private fun PathBuilder.eye() {
        moveTo(2.8f, 12f); quadTo(6.5f, 5.8f, 12f, 5.8f); quadTo(17.5f, 5.8f, 21.2f, 12f); quadTo(17.5f, 18.2f, 12f, 18.2f); quadTo(6.5f, 18.2f, 2.8f, 12f); close()
    }
    private fun PathBuilder.person() {
        circle(12f, 8.5f, 3.5f); moveTo(5f, 20f); quadTo(5f, 14.5f, 12f, 14.5f); quadTo(19f, 14.5f, 19f, 20f)
    }
}
