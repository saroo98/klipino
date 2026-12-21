package app.klipino

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** The launcher draws the widget's layouts, and it accepts only a few kinds of view. Any other makes it show an error box instead of the widget or its preview. */
class WidgetLayoutTest {
    private val allowed=setOf("LinearLayout","FrameLayout","RelativeLayout","GridLayout","TextView","ImageView","ImageButton","Button",
        "ListView","GridView","StackView","ProgressBar","Chronometer","TextClock","AnalogClock","ViewFlipper","AdapterViewFlipper","ViewStub")
    @Test fun widgetLayoutsUseOnlyViewsTheLauncherAccepts() {
        val layouts=File("src/main/res/layout").listFiles { file -> file.name.startsWith("widget_") && file.extension=="xml" }!!
        assertTrue("The widget, its rows and its preview are checked",layouts.map { it.name }.containsAll(listOf("widget_history.xml","widget_row.xml","widget_preview.xml")))
        layouts.forEach { file ->
            Regex("<([A-Za-z.]+)[\\s>]").findAll(file.readText().replace(Regex("<!--.*?-->",RegexOption.DOT_MATCHES_ALL),"")).map { it.groupValues[1] }
                .forEach { tag -> assertTrue("${file.name} uses <$tag>, which the launcher cannot draw",tag in allowed) }
        }
    }
    /** The widget picks its layout for a size by what it expects the layouts to measure: those numbers must be the layouts' own. */
    @Test fun theSizesTheWidgetChoosesByMatchItsLayouts() {
        fun dp(file:String,id:String,attribute:String):Float {
            val element=Regex("<[A-Za-z]+[^<>]*android:id=\"@\\+id/$id\"[^<>]*>").find(File("src/main/res/layout/$file").readText())!!.value
            return Regex("android:$attribute=\"(\\d+)dp\"").find(element)!!.groupValues[1].toFloat()
        }
        assertEquals(app.klipino.ui.WidgetSpace.AROUND,dp("widget_history.xml","widget_root","paddingTop")+dp("widget_history.xml","widget_root","paddingBottom"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.LINE,dp("widget_history.xml","widget_open","minHeight"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.LINE,dp("widget_history.xml","widget_state","minHeight"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.DIVIDER,dp("widget_history.xml","widget_list","dividerHeight"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.ROW,dp("widget_row.xml","widget_row","minHeight"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.ROW_PADDING,dp("widget_row.xml","widget_row","paddingTop"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.ROW_PADDING,dp("widget_row.xml","widget_row","paddingBottom"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.PICTURES_PADDING,dp("widget_images.xml","widget_images","paddingTop"),0f)
        assertEquals(app.klipino.ui.WidgetSpace.PICTURES_PADDING,dp("widget_images.xml","widget_images","paddingBottom"),0f)
    }
    /** On a 720x1600 phone the launcher gave the widget 152, 237 and 321dp at 4x2, 4x3 and 4x4. With the default settings the pictures hid two rows. */
    @Test fun twoWholeRowsAtTheDefaultSize() {
        // Two lines of 14sp text, medium pictures (48dp with 4dp around), recording, font size as set by default.
        val (plain,pictures)=app.klipino.ui.WidgetSpace.heights(2,14f,1f,false,56)
        assertTrue("4x2 shows the heading and the rows",152f<plain)
        assertTrue("4x3 shows the heading and two whole rows, without pictures",237f in plain..pictures)
        assertTrue("4x4 shows the pictures too",321f>=pictures)
        // A recorder that needs the person adds its line; at 4x3 there is still room for both and two rows.
        assertTrue(237f>=app.klipino.ui.WidgetSpace.heights(2,14f,1f,true,56).first)
        // Each row taller (three lines of large text): the heading gives way to the state line sooner, the pictures later.
        val tall=app.klipino.ui.WidgetSpace.heights(3,16f,1f,true,56)
        assertTrue(tall.first>plain+50f && tall.second-tall.first==pictures-plain)
    }
    @Test fun thePreviewInTheWidgetListIsTheFilledOne() {
        assertTrue(File("src/main/res/xml/history_widget_info.xml").readText().contains("android:previewLayout=\"@layout/widget_preview\""))
    }
}
