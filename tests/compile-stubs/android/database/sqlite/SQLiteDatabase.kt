package android.database.sqlite
import android.content.ContentValues
import android.database.Cursor
open class SQLiteDatabase {
    fun execSQL(sql:String){}
    fun execSQL(sql:String,arguments:Array<out Any?>){}
    fun beginTransaction(){}
    fun setTransactionSuccessful(){}
    fun endTransaction(){}
    fun insertOrThrow(table:String, nullColumnHack:String?, values:ContentValues):Long=1
    fun insertWithOnConflict(table:String,nullColumnHack:String?, values:ContentValues,conflictAlgorithm:Int):Long=1
    fun update(table:String,values:ContentValues,whereClause:String,whereArgs:Array<String>):Int=1
    fun delete(table:String,whereClause:String,whereArgs:Array<String>):Int=1
    fun rawQuery(sql:String,whereArgs:Array<String>?):Cursor=throw UnsupportedOperationException()
    companion object {const val CONFLICT_REPLACE=5;const val CONFLICT_IGNORE=4}
}
open class SQLiteOpenHelper(context:android.content.Context,name:String, factory:Any?,version:Int) {
    val writableDatabase:SQLiteDatabase=SQLiteDatabase()
    val readableDatabase:SQLiteDatabase=SQLiteDatabase()
    open fun onCreate(db:SQLiteDatabase){}
    open fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){}
}
