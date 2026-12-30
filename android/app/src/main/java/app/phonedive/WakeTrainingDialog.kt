package app.phonedive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Explicit enrollment UI. Records three examples, stores only normalized acoustic features on device. */
internal object WakeTrainingDialog {
    fun show(activity: Activity, onSaved: () -> Unit) {
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            Toast.makeText(activity,R.string.voice_mic_missing,Toast.LENGTH_LONG).show();return
        }
        AgentService.instance?.endSession("wake training")
        val existing=WakeProfileStore.load(activity)
        val main=Handler(Looper.getMainLooper());val capture=WakeAudioCapture();val samples=mutableListOf<Array<FloatArray>>()
        val d=activity.resources.displayMetrics.density; fun px(v:Int)=(v*d).toInt()
        val content=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(px(22),px(10),px(22),px(8))}
        val input=EditText(activity).apply{setSingleLine();setText(existing?.phrase ?: "يا ملك");hint=activity.getString(R.string.wake_train_phrase);setTextColor(DivePalette.INK);setHintTextColor(DivePalette.MUTED);background=diveFieldDrawable(d);setPadding(px(14),px(12),px(14),px(12))}
        val note=TextView(activity).apply{text=activity.getString(R.string.wake_train_intro);textSize=14f;setTextColor(DivePalette.DETAIL);setPadding(0,px(12),0,px(10))}
        val status=TextView(activity).apply{text=activity.getString(R.string.wake_train_count,0);textSize=15f;setTextColor(DivePalette.INK)}
        val record=Button(activity).apply{text=activity.getString(R.string.wake_train_record);isAllCaps=false;setTextColor(Color.WHITE);background=diveGradientPill(d,DivePalette.SKY_START,DivePalette.SKY_DEEP)}
        content.addView(input);content.addView(note);content.addView(status);content.addView(record,LinearLayout.LayoutParams(-1,-2).apply{topMargin=px(10)})
        val dialog=AlertDialog.Builder(activity,android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.wake_train_title).setView(content).setNegativeButton(android.R.string.cancel,null)
            .setNeutralButton(R.string.wake_train_reset,null).setPositiveButton(R.string.wake_train_save,null).create()
        var closed=false
        dialog.setOnDismissListener{closed=true;capture.stop();main.removeCallbacksAndMessages(null)}
        dialog.setOnShowListener {
            val save=dialog.getButton(AlertDialog.BUTTON_POSITIVE);save.isEnabled=false
            val reset=dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            fun resetNew(){capture.stop();samples.clear();input.isEnabled=true;status.text=activity.getString(R.string.wake_train_count,0);save.isEnabled=false;record.isEnabled=true}
            reset.setOnClickListener{resetNew()}
            record.setOnClickListener {
                val text=input.text.toString().trim()
                if(text.length !in 2..48){input.error=activity.getString(R.string.wake_train_phrase);return@setOnClickListener}
                if(samples.size>=3||capture.active)return@setOnClickListener
                input.isEnabled=false;record.isEnabled=false;save.isEnabled=false;reset.isEnabled=false
                activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken,0)
                status.text=activity.getString(R.string.wake_train_speak)
                capture.start(continuous=false,onSegment={pcm->
                    val feature=WakeAcoustics.features(pcm)
                    main.post {
                        if(closed)return@post
                        capture.stop();reset.isEnabled=true
                        if(feature==null){status.text=activity.getString(R.string.wake_train_retry);record.isEnabled=true}
                        else {
                            samples.add(feature);status.text=activity.getString(R.string.wake_train_count,samples.size)
                            if(samples.size==3){
                                val good=WakeAcoustics.calibration(samples)
                                if(good==null){status.text=activity.getString(R.string.wake_train_inconsistent);save.isEnabled=false;record.isEnabled=false}
                                else {status.text=activity.getString(R.string.wake_train_ready);save.isEnabled=true;record.isEnabled=false}
                            }else record.isEnabled=true
                        }
                    };true
                },onFailure={main.post{if(!closed){reset.isEnabled=true;record.isEnabled=true;status.text=activity.getString(R.string.wake_train_retry)}}})
            }
            save.setOnClickListener{
                val threshold=WakeAcoustics.calibration(samples)?:return@setOnClickListener
                val profile=WakeProfile(input.text.toString().trim(),samples.toList(),threshold)
                if(WakeProfileStore.save(activity,profile)){Prefs(activity).arabicWakeWord=true;dialog.dismiss();onSaved()}
                else status.text=activity.getString(R.string.wake_train_retry)
            }
        }
        dialog.show()
    }
}
