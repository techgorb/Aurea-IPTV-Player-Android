package org.xmlpull.v1
import java.io.InputStream
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
interface XmlPullParser {
    companion object {
        const val END_DOCUMENT=1
        const val START_TAG=2
        const val END_TAG=3
        const val TEXT=4
    }
    val eventType:Int
    val name:String?
    fun setInput(stream:InputStream,encoding:String)
    fun next():Int
    fun nextText():String
    fun getAttributeValue(namespace:String?,name:String):String?
}
class TestPullParser:XmlPullParser {
    private lateinit var reader:XMLStreamReader
    override val eventType:Int get()=convert(reader.eventType)
    override val name:String? get()=if(reader.isStartElement || reader.isEndElement)reader.localName else null
    override fun setInput(stream:InputStream,encoding:String) {
        reader=XMLInputFactory.newFactory().createXMLStreamReader(stream,encoding)
    }
    private fun convert(code:Int)=when(code) {
        XMLStreamConstants.START_ELEMENT -> XmlPullParser.START_TAG
        XMLStreamConstants.END_ELEMENT -> XmlPullParser.END_TAG
        XMLStreamConstants.END_DOCUMENT -> XmlPullParser.END_DOCUMENT
        else -> XmlPullParser.TEXT
    }
    override fun next():Int=convert(reader.next())
    override fun nextText():String {
        val output=StringBuilder()
        while(reader.hasNext()) {
            when(reader.next()) {
                XMLStreamConstants.CHARACTERS,XMLStreamConstants.CDATA -> output.append(reader.text)
                XMLStreamConstants.END_ELEMENT -> return output.toString()
            }
        }
        return output.toString()
    }
    override fun getAttributeValue(namespace:String?,name:String):String?=reader.getAttributeValue(namespace,name)
}
