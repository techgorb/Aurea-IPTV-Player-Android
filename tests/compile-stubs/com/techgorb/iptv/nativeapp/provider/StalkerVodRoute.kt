package com.techgorb.iptv.nativeapp.provider
object StalkerVodRoute {fun decode(x:String):Pair<String?,String> {val i=x.indexOf("::");return if(i<0)null to x else x.take(i) to x.drop(i+2)}}
