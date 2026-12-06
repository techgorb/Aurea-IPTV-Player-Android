package com.techgorb.iptv.nativeapp.ui

import org.json.JSONObject

/** Provider metadata is optional; never fabricate descriptions, ratings or release years. */
data class VodMetadata(val description:String="",val year:String="",val rating:String="",
    val genres:String="",val cast:String="",val backdrop:String="",val duration:String="",
    val director:String="",val tmdbId:String="",val imdbId:String="",val language:String="",val originalTitle:String="") {
    companion object {
        fun parse(raw:String):VodMetadata {
            val data=runCatching {JSONObject(raw)}.getOrNull() ?:return VodMetadata()
            fun read(vararg names:String):String {
                for(name in names) {
                    val value=data.optString(name,"").trim()
                    if(value.isNotBlank() && value!="null" && value!="false")return value.take(1800)
                }
                return ""
            }
            val nested=data.optJSONObject("info") ?: data.optJSONObject("movie_data")
            fun field(vararg names:String):String {
                val direct=read(*names)
                if(direct.isNotBlank())return direct
                for(name in names) {
                    val nestedValue=nested?.optString(name,"")?.trim().orEmpty()
                    if(nestedValue.isNotBlank() && nestedValue!="null")return nestedValue.take(1800)
                }
                return ""
            }
            return VodMetadata(
                description=field("description","descr","plot","storyline","overview"),
                year=field("year","release_date","released","movie_year"),
                rating=field("rating_imdb","imdb_rating","rating","kinopoisk_rating"),
                genres=field("genres_str","genre","genres"),
                cast=field("actors","cast","stars"),
                backdrop=field("backdrop","backdrop_path","background","fanart","screenshot_uri"),
                duration=field("duration","time","runtime"),
                director=field("director","directors"),
                tmdbId=field("tmdb_id","tmdb","tmdbid"),
                imdbId=field("imdb_id","imdb","imdbid"),
                language=field("language","lang","original_language"),
                originalTitle=field("original_title","originalname","original_name")
            )
        }
    }
}
