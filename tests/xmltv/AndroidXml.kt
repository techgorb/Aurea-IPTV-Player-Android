package android.util
import org.xmlpull.v1.XmlPullParser
fun unused() {}
object Xml {
    fun newPullParser():XmlPullParser=org.xmlpull.v1.TestPullParser()
}
