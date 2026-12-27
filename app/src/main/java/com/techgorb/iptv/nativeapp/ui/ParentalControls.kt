package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Explicit category locks. A PIN is never a restriction unless a category is selected. */
object ParentalControls {
    private const val STORE="native_tv_parental"
    private const val ITERATIONS=125_000
    private val unlocked=mutableMapOf<String,Long>()
    private fun prefs(context:Context)=context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
    private fun key(sourceId:Long,kind:Kind,categoryId:String)="$sourceId:${kind.name}:$categoryId"
    fun configured(context:Context)=prefs(context).contains("pin_salt") || prefs(context).contains("pin_hash")
    private fun derive(pin:String,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(pin.toCharArray(),salt,ITERATIONS,256)
        return try {SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded}
        finally {spec.clearPassword()}
    }
    fun check(context:Context,pin:String):Boolean {
        val pref=prefs(context)
        val now=android.os.SystemClock.elapsedRealtime()
        // Monotonic elapsedRealtime is unaffected by manual clock edits.
        if(now < pref.getLong("pin_lock_until_elapsed",0L))return false
        val success=runCatching {
            val salt=pref.getString("pin_salt",null)
            if(salt!=null) {
                val raw=android.util.Base64.decode(salt,android.util.Base64.NO_WRAP)
                val stored=android.util.Base64.decode(pref.getString("pin_verifier","").orEmpty(),android.util.Base64.NO_WRAP)
                MessageDigest.isEqual(stored,derive(pin,raw))
            } else {
                val legacy=pref.getString("pin_hash",null) ?: return@runCatching false
                val hash=MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
                    .joinToString("") {"%02x".format(it)}
                val accepted=MessageDigest.isEqual(legacy.toByteArray(),hash.toByteArray())
                if(accepted)setPin(context,pin) // migrate legacy verifier on successful unlock
                accepted
            }
        }.getOrDefault(false)
        if(success)pref.edit().putInt("pin_failures",0)
            .remove("pin_lock_until_elapsed").remove("pin_lock_until").apply()
        else {
            val failures=pref.getInt("pin_failures",0)+1
            val lock=if(failures>=5)now+60_000L*(1L shl (failures-5).coerceAtMost(3)) else 0L
            pref.edit().putInt("pin_failures",failures)
                .putLong("pin_lock_until_elapsed",lock).apply()
        }
        return success
    }
    fun setPin(context:Context,pin:String) {
        require(pin.length in 4..8 && pin.all(Char::isDigit))
        val salt=ByteArray(16).also {SecureRandom().nextBytes(it)}
        val verifier=derive(pin,salt)
        prefs(context).edit().putString("pin_salt",android.util.Base64.encodeToString(salt,android.util.Base64.NO_WRAP))
            .putString("pin_verifier",android.util.Base64.encodeToString(verifier,android.util.Base64.NO_WRAP))
            .remove("pin_hash").putInt("pin_failures",0).remove("pin_lock_until")
            .remove("pin_lock_until_elapsed").apply()
        unlocked.clear()
    }
    fun locked(context:Context,sourceId:Long,kind:Kind,categoryId:String):Boolean =
        configured(context) && categoryId.isNotBlank() && categoryId!="*" &&
            prefs(context).getStringSet("locked_$sourceId",emptySet())?.contains(key(sourceId,kind,categoryId))==true
    /** A locked category is concealed, including content in All, search, and Home.
     * Unlocking a category is managed from protected settings; browsing never prompts
     * with the locked title visible in the list.
     */
    fun visibleMedia(context:Context,item:MediaEntry):Boolean =
        !com.techgorb.iptv.nativeapp.data.ProfileStore.hiddenForKids(context,item.categoryName,item.name,item.stalkerMeta) &&
        !locked(context,item.sourceId,item.kind,item.categoryId) &&
        item.extraCategoryIds.none {locked(context,item.sourceId,item.kind,it)}

    /** True while any category of [item] is locked and not unlocked in the last 15 minutes. */
    fun lockedNow(context:Context,item:MediaEntry):Boolean =
        configured(context) && (listOf(item.categoryId)+item.extraCategoryIds)
            .any {it.isNotBlank() && needsUnlock(context,item.sourceId,item.kind,it)}

    fun setLocked(context:Context,sourceId:Long,kind:Kind,categoryId:String,value:Boolean) {
        val pref=prefs(context)
        val name="locked_$sourceId"
        val list=pref.getStringSet(name,emptySet()).orEmpty().toMutableSet()
        val id=key(sourceId,kind,categoryId)
        if(value)list.add(id) else list.remove(id)
        pref.edit().putStringSet(name,list).apply()
        context.getSharedPreferences("native_tv_sources",Context.MODE_PRIVATE).let {state ->
            state.edit().putLong("catalog_revision",state.getLong("catalog_revision",0L)+1L).apply()
        }
        unlocked.remove(id)
    }
    fun needsUnlock(context:Context,sourceId:Long,kind:Kind,categoryId:String):Boolean {
        val id=key(sourceId,kind,categoryId)
        return locked(context,sourceId,kind,categoryId) &&
            (unlocked[id] ?: 0L)<=android.os.SystemClock.elapsedRealtime()
    }
    /** UI callback only runs after a successful PIN check. Cancel does not play content. */
    fun requireUnlock(activity:Activity,sourceId:Long,kind:Kind,categoryId:String,onGranted:()->Unit) {
        val id=key(sourceId,kind,categoryId)
        if(!needsUnlock(activity,sourceId,kind,categoryId)) {
            onGranted();return
        }
        askPin(activity,"Locked category") {
            unlocked[id]=android.os.SystemClock.elapsedRealtime()+15*60_000L
            onGranted()
        }
    }
    /** Create the parental PIN (4–8 digits, typed twice). */
    fun askNewPin(activity:Activity,title:String,onSet:()->Unit) {
        // The app's own text box (with the TV outline), not Android's plain one.
        fun field(h:String)=MobileUi.input(activity,h).apply {
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters=arrayOf(android.text.InputFilter.LengthFilter(8))
        }
        val first=field("New PIN (4–8 digits)");val second=field("Repeat PIN")
        val box=android.widget.LinearLayout(activity).apply {
            orientation=android.widget.LinearLayout.VERTICAL
            val pad=(20*activity.resources.displayMetrics.density).toInt();setPadding(pad,0,pad,0)
            val h=(48*activity.resources.displayMetrics.density).toInt();val gap=(8*activity.resources.displayMetrics.density).toInt()
            addView(first,android.widget.LinearLayout.LayoutParams(-1,h).apply{topMargin=gap})
            addView(second,android.widget.LinearLayout.LayoutParams(-1,h).apply{topMargin=gap})
        }
        val dialog=TvAlertBuilder(activity).setTitle(title).setView(box)
            .setMessage("Needed to leave the Kids profile or open locked categories.")
            .setNegativeButton("Not now",null).setPositiveButton("Save PIN",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a=first.text.toString();val b=second.text.toString()
                when {
                    !a.matches(Regex("\\d{4,8}")) -> Toast.makeText(activity,"Use 4 to 8 digits",Toast.LENGTH_SHORT).show()
                    a!=b -> Toast.makeText(activity,"The two PINs don't match",Toast.LENGTH_SHORT).show()
                    else -> {setPin(activity.applicationContext,a);dialog.dismiss();onSet()}
                }
            }
        }
        dialog.show()
    }
    fun askPin(activity:Activity,title:String,onGranted:()->Unit) {
        val field=MobileUi.input(activity,"PIN").apply {
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters=arrayOf(android.text.InputFilter.LengthFilter(8))
        }
        val pinBox=android.widget.LinearLayout(activity).apply {
            val pad=(20*activity.resources.displayMetrics.density).toInt();setPadding(pad,(8*activity.resources.displayMetrics.density).toInt(),pad,0)
            addView(field,android.widget.LinearLayout.LayoutParams(-1,(48*activity.resources.displayMetrics.density).toInt()))
        }
        val dialog=TvAlertBuilder(activity).setTitle(title).setView(pinBox)
            .setNegativeButton("Cancel",null).setPositiveButton("Unlock",null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin=field.text.toString()
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
                (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycleScope?.launch {
                    val accepted=withContext(Dispatchers.Default) {check(activity.applicationContext,pin)}
                    if(!activity.isFinishing && dialog.isShowing) {
                        if(accepted) {dialog.dismiss();onGranted()}
                        else {
                            field.text.clear()
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                            Toast.makeText(activity,"Incorrect PIN or temporarily locked",Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }
}
