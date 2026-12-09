package io.github.antonkulaga.glucowatch.phone

import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import glucowatch.core.PredictionChecks
import kotlinx.coroutines.*
import java.io.File

class PredictionDetailActivity:PhoneScreenActivity(PhoneDestination.ANALYSIS) {
    private val scope=MainScope()
    private var job:Job?=null
    private val repository by lazy {HealthHistoryRepository(this)}
    private lateinit var body:LinearLayout
    private var panel:PredictionComparisonPanel?=null
    private var displayedAccount:String?=null
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(10),dp(16),dp(24))}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(body)})
    }
    override fun onStart(){super.onStart();job=scope.launch {while(isActive){load();delay(30_000)}}}
    override fun onStop(){job?.cancel();super.onStop()}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    private suspend fun load(){
        try {
            val account=repository.account()
            if(displayedAccount!=account){body.removeAllViews();panel=null;displayedAccount=account}
            val file=File(filesDir,PredictionChecks.FILE_NAME)
            val checks=withContext(Dispatchers.IO){PhonePredictionArchive(this@PredictionDetailActivity).load(at=if(intent.hasExtra(EXTRA_SAVED_AT))intent.getLongExtra(EXTRA_SAVED_AT,0)else null).asReversed()}
            val check=if(intent.hasExtra(EXTRA_SAVED_AT))checks.firstOrNull {it.savedAt==intent.getLongExtra(EXTRA_SAVED_AT,0)}else checks.getOrNull(intent.getIntExtra(EXTRA_INDEX,0))
            if(check==null){finish();return}
            if(check.accountKey!=account){
                body.removeAllViews();panel=null
                body.addView(TextView(this).apply {setTextColor(Brand.TEXT);textSize=18f;text=if(check.accountKey==null)"This older forecast did not record its account. Confirm the profile before matching it to health history."else"This forecast belongs to another source profile. Switch back to that profile to view its observations."})
                if(check.accountKey==null)body.addView(Button(this).apply {text="Link this older forecast to current profile";Brand.style(this,false);setOnClickListener {
                    AlertDialog.Builder(this@PredictionDetailActivity).setTitle("Same person and source profile?")
                        .setMessage("Link this saved forecast to ${PhoneSettingsStore(this@PredictionDetailActivity).load().sourceLabel} for local comparisons. Its recorded model name will be kept.")
                        .setPositiveButton("Link forecast"){_,_->scope.launch {withContext(Dispatchers.IO){PredictionChecks.bind(file,check.savedAt,account)};load()}}
                        .setNegativeButton("Cancel",null).show()
                }})
                return
            }
            val data=repository.comparison(check)
            if(panel==null){body.removeAllViews();panel=PredictionComparisonPanel(this).also(body::addView)}
            panel!!.bind(data)
        }catch(e:CancellationException){throw e}
        catch(e:Exception){body.removeAllViews();panel=null;body.addView(TextView(this).apply {setTextColor(Brand.MUTED);text="Comparison unavailable: ${e.message}"})}
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    companion object {const val EXTRA_INDEX="index";const val EXTRA_SAVED_AT="savedAt"}
}
