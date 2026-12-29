package io.github.antonkulaga.glucowatch.phone

import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.time.LocalDate

/** Local synthetic CSVs exercise real blob capture and the two-source wizard without a login or network. */
class ExportPortalPreviewActivity : ExportPortalActivity() {
    override fun preferExternalBrowser() = intent.getBooleanExtra("externalFixture", false) || super.preferExternalBrowser()
    override fun externalAddress(address: String): String = intent.getStringExtra("fixtureBase")?.let { base ->
        "$base/${if (intent.getStringExtra("portal") == "CARELINK") "pump" else "sensor"}?start=${intent.getStringExtra("start")}&end=${intent.getStringExtra("end")}"
    } ?: address
    /** Dexcom's two sign-in steps as invented forms, one that appears late, and pages that must stay empty. It shows what the fields hold. */
    private fun loginPage() = """
        <!doctype html><html><meta name="viewport" content="width=device-width,initial-scale=1"><body style="font:16px sans-serif;padding:16px">
        <h3>Sign-in fixture</h3><div id="form"></div><div id="keys"></div>
        <p id="seen">waiting</p><p id="sent">not submitted</p>
        <script>
          const box=document.getElementById('form'), at=id=>document.getElementById(id);
          const choice='<input type="radio" name="m" id="mat-radio-phone-button-input">phone <input type="radio" name="m" id="mat-radio-email-button-input" checked>email ';
          const name='<input id="email-input" type="text">', secret='<input id="password" type="password">';
          const account=n=>'<input id="usernameLogin" type="text" value="'+n+'">';
          const pages={
            'Name step': choice+name,
            'Name step resets': choice+name,
            'Phone chosen': choice.replace(' checked','').replace('button-input">phone','button-input" checked>phone')+name,
            'Password step': account('Invented-User')+secret,
            'Other account': account('someone-else')+secret,
            'Not a sign-in': '<input name="username" autocomplete="username"><input type="password" name="password">',
            'CareLink': '<input id="username" name="username" autocomplete="username"><input id="password" name="password" type="password" autocomplete="current-password">',
            'CareLink new password': '<input id="username" name="username" autocomplete="username"><input id="password" type="password" autocomplete="new-password">',
            'Newsletter': name,
            'New password': account('invented-user')+secret+'<input type="password" id="again">'
          };
          function form(label) {
            box.innerHTML='<form onsubmit="document.getElementById(\'sent\').textContent=\'SUBMITTED\';return false">'+pages[label]+'</form>';
            if(label==='Name step resets') { const e=at('email-input'); let wiped=false; e.addEventListener('input',()=>{ if(!wiped) { wiped=true; setTimeout(()=>{e.value=''},100); } }); }
          }
          for(const label in pages) { const b=document.createElement('button'); b.textContent=label; b.style.padding='10px'; b.onclick=()=>form(label); at('keys').append(b,' '); }
          setTimeout(()=>form('Name step'),1500);
          const session=document.createElement('p'); session.textContent='session: '+(document.cookie||'none'); document.body.append(session); document.cookie='signedin=yes; max-age=86400; path=/';
          setInterval(()=>{at('seen').textContent='fields: '+[...box.querySelectorAll('input:not([type=radio])')].map(e=>(e.id||e.name)+'='+(e.value||'empty')).join(', ')},300);
        </script></body></html>
    """.trimIndent()

    private fun syntheticCsv(): String {
        val carelink = intent.getStringExtra("portal") == "CARELINK"
        val start = LocalDate.parse(intent.getStringExtra("start"))
        val end = LocalDate.parse(intent.getStringExtra("end"))
        return buildString {
            append(if (carelink) "Date,Time,Bolus Volume Delivered (U),BWZ Carb Input (grams)\n"
                else "Timestamp (YYYY-MM-DDThh:mm:ss),Event Type,Glucose Value (mg/dL)\n")
            var day = start
            while (!day.isAfter(end)) {
                append(if (carelink) "${day.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu"))},12:00:00,1.5,20\n"
                    else "${day}T12:00:00,Glucose,125\n")
                day = day.plusDays(1)
            }
        }
    }

    override fun interceptPortalRequest(request: WebResourceRequest): WebResourceResponse? {
        if (request.url.path != "/api/subject/fixture/export") return null
        val mode = intent.getStringExtra("mode") ?: "blob"
        val allowed = request.method == "POST" && (mode == "form" || request.requestHeaders["Authorization"] == "Bearer synthetic-only")
        return WebResourceResponse(if (allowed) "text/csv" else "text/html", "utf-8",
            if (allowed) 200 else 401, if (allowed) "OK" else "Unauthorized",
            mapOf("Content-Disposition" to "attachment; filename=synthetic.csv"),
            (if (allowed) syntheticCsv() else "<html>Sign in</html>").byteInputStream())
    }

    override fun loadPortal(view: WebView, address: String) {
        val start = LocalDate.parse(intent.getStringExtra("start"))
        val end = LocalDate.parse(intent.getStringExtra("end"))
        val carelink = intent.getStringExtra("portal") == "CARELINK"
        val popup = intent.getBooleanExtra("popup", false)
        val mode = intent.getStringExtra("mode") ?: if (popup) "popup" else "blob"
        if (mode == "live") {
            // Which fields the real page has and how long their text is; never the text.
            view.postDelayed(object : Runnable { override fun run() {
                view.evaluateJavascript("location.origin+location.pathname+' '+[...document.querySelectorAll('input')].map(e=>[e.id,e.type,e.value.length,e.glucoTries||0,!!e.glucoTouched].join(' ')).join('; ')") { android.util.Log.i("PortalFields", it) }
                view.postDelayed(this, 2000) } }, 2000)
            return view.loadUrl(address)
        }
        if (mode == "login") {
            val base = intent.getStringExtra("at") ?: address
            return view.loadDataWithBaseURL(base, loginPage(), "text/html", "utf-8", base)
        }
        val csv = syntheticCsv()
        val html = """
            <!doctype html><html><meta name="viewport" content="width=device-width,initial-scale=1">
            <body style="font:18px sans-serif;padding:24px;${if (intent.getBooleanExtra("wide", false)) "width:1200px" else ""}"><h2>${if (carelink) "CareLink" else "Clarity"} download fixture</h2>
            <p>Synthetic data only. $start to $end. No network or login.</p>
            <button style="padding:20px" onclick="downloadCsv()">Download CSV</button>
            <script>
              function downloadCsv() {
                const mode=${org.json.JSONObject.quote(mode)}, csv=${org.json.JSONObject.quote(csv)};
                if (mode==='fetch') {
                  fetch('/api/subject/fixture/export',{method:'POST',headers:{Authorization:'Bearer synthetic-only'},body:'dates=fixture'}).then(r=>r.text());
                  return;
                }
                if (mode==='xhr') {
                  const xhr=new XMLHttpRequest(); xhr.open('POST','/api/subject/fixture/export');
                  xhr.setRequestHeader('Authorization','Bearer synthetic-only'); xhr.send('dates=fixture'); return;
                }
                if (mode==='form') {
                  const form=document.createElement('form'); form.method='POST'; form.action='/api/subject/fixture/export';
                  const field=document.createElement('input'); field.type='hidden'; field.name='accessToken'; field.value='synthetic-only';
                  form.append(field); document.body.append(form); form.submit(); return;
                }
                let target=window;
                if (mode==='popup') target=window.open('about:blank','_blank');
                if (mode==='iframe') {
                  const frame=document.createElement('iframe'); frame.id='export-frame'; document.body.append(frame); target=frame.contentWindow;
                }
                if (!target) { document.body.append('Download window was blocked'); return; }
                function collect() {
                  const a = target.document.createElement('a');
                  a.href = target.URL.createObjectURL(new target.Blob([csv], {type:'text/csv'}));
                  a.download = 'synthetic.csv'; target.document.body.appendChild(a); a.click();
                  target.URL.revokeObjectURL(a.href); a.remove();
                  if (mode==='iframe') document.getElementById('export-frame').remove();
                  if (mode==='popup') target.close();
                }
                if (target === window) collect(); else setTimeout(collect, 500);
              }
            </script></body></html>
        """.trimIndent()
        view.loadDataWithBaseURL(address, html, "text/html", "utf-8", address)
    }
}
