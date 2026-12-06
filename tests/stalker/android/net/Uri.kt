package android.net
class Uri private constructor(val raw:String) {
    companion object { fun parse(raw:String)=Uri(raw) }
}
