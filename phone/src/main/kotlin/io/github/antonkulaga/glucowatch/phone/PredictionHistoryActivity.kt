package io.github.antonkulaga.glucowatch.phone

import android.content.Intent
import android.os.Bundle
import android.widget.*
import glucowatch.core.*
import kotlinx.coroutines.*
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter

class PredictionHistoryActivity:PhoneScreenActivity(PhoneDestination.ANALYSIS) {
    private val scope=MainScope();private var job:Job?=null
    private lateinit var body:LinearLayout
    private var lastSignature:String?=null
    private var before=Long.MAX_VALUE
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(24))}
        setContentView(ScrollView(this).apply {setBackgroundColor(Brand.BACKGROUND);addView(body)})
    }
    override fun onStart(){super.onStart();lastSignature=null;body.removeAllViews();job=scope.launch {while(isActive){load();delay(30_000)}}}
    override fun onStop(){job?.cancel();super.onStop()}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    private suspend fun load(){
        val repository=HealthHistoryRepository(this);val account=repository.account()
        try {
            val pageBefore=before
            val checks=withContext(Dispatchers.IO){PhonePredictionArchive(this@PredictionHistoryActivity).load(before=pageBefore).asReversed()}
            val loaded=checks.map {it to if(it.accountKey==account)repository.comparison(it)else null}
            check(repository.account()==account){"Source changed."}
            if(before!=pageBefore)return
            val signature=account+loaded.map {(saved,d)->listOf(saved,d?.review?.status,d?.glucose,d?.rows).hashCode()}.joinToString()
            if(signature==lastSignature)return
            lastSignature=signature
            val scroll=body.parent as? ScrollView;val scrollY=scroll?.scrollY?:0
            body.removeAllViews()
            text("Prediction comparisons",26f)
            text("Saved forecast: grey dashes · Observed glucose: white. Missing observations stay blank. Tap a forecast for the slider and treatment timeline.",14f)
            if(checks.isEmpty())text("No saved forecasts for this profile. Use Analysis → Predictions → Check prediction to record the selected model's forecast.")
            if(before!=Long.MAX_VALUE)body.addView(Button(this).apply {text="Newest forecasts";Brand.style(this,false);setOnClickListener {before=Long.MAX_VALUE;lastSignature=null;scope.launch {load()}}})
            val clock=DateTimeFormatter.ofPattern("EEE d MMM yyyy HH:mm").withZone(ZoneId.systemDefault())
            loaded.forEach {(saved,data)->
                val card=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(0,dp(14),0,dp(14));isClickable=true;isFocusable=true
                    contentDescription="Forecast ${clock.format(Instant.ofEpochMilli(saved.savedAt))} ${ForecastReviewer.title(saved.prediction.modelId)}"
                    setOnClickListener {startActivity(Intent(this@PredictionHistoryActivity,PredictionDetailActivity::class.java).putExtra(PredictionDetailActivity.EXTRA_SAVED_AT,saved.savedAt))}
                }
                text("${clock.format(Instant.ofEpochMilli(saved.savedAt))} · ${ForecastReviewer.title(saved.prediction.modelId)}",18f,card)
                val from=saved.originAt?:saved.savedAt;val end=saved.prediction.points.maxOf {it.timeMillis}
                text("${((end-from)/60_000).coerceAtLeast(0)} min · ${data?.review?.status?:"Older forecast: profile confirmation needed"}",14f,card)
                if(data!=null)card.addView(ImageView(this).apply {setImageBitmap(predictionComparison(saved,data.glucose,resources.displayMetrics.widthPixels-dp(32),dp(190),rows=data.rows,unit=data.unit));contentDescription="Observed glucose and saved model forecast"},LinearLayout.LayoutParams(-1,dp(190)))
                body.addView(card)
            }
            if(checks.size==40)body.addView(Button(this).apply {text="Older forecasts";Brand.style(this,false);setOnClickListener {before=checks.last().savedAt;lastSignature=null;scope.launch {load()}}})
            scroll?.post {scroll.scrollTo(0,scrollY)}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){body.removeAllViews();text("Could not load forecast history: ${e.message}")}
    }
    private fun text(value:String,size:Float=16f,parent:LinearLayout=body){parent.addView(TextView(this).apply {text=value;textSize=size;setTextColor(if(size<16)Brand.MUTED else Brand.TEXT);setPadding(0,dp(5),0,dp(5))})}
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
}
