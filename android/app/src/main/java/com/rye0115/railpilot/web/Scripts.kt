package com.rye0115.railpilot.web

import org.json.JSONArray
import org.json.JSONObject

/**
 * Scripts injected into the official kyfw.12306.cn page.
 *
 * Async fetch scripts deliver results through the RailPilot JS bridge
 * (see RailWebView.Bridge). DOM scripts are synchronous and return plain
 * objects, so evaluateJavascript hands back ready-to-parse JSON.
 * Every step mirrors the desktop flow in railpilot/rail/checkout.py.
 */
object Scripts {

    private fun jsString(s: String): String {
        val j = JSONObject().put("v", s).toString()
        return j.substring(j.indexOf(':') + 1, j.length - 1)
    }

    /** POST /otn/login/checkUser with the same body the official page uses. */
    fun checkUser(): String = """
        (function(){
          fetch('/otn/login/checkUser', {
            method:'POST', credentials:'include',
            headers:{'Content-Type':'application/x-www-form-urlencoded; charset=UTF-8','X-Requested-With':'XMLHttpRequest'},
            body:'_json_att='
          }).then(function(r){
            if (!r.ok) { window.RailPilot.onCheckUser('{"flag":null,"http":' + r.status + '}'); return null; }
            return r.json();
          }).then(function(j){
            if (j === null || j === undefined) return;
            window.RailPilot.onCheckUser(JSON.stringify({flag: !!(j && j.data && j.data.flag === true)}));
          }).catch(function(){
            window.RailPilot.onCheckUser('{"flag":null,"err":1}');
          });
        })();
    """.trimIndent()

    /** Same-origin leftTicket queryG fetch; mirrors the desktop query URL. */
    fun query(date: String, fromCode: String, toCode: String): String = """
        (function(){
          var u = '/otn/leftTicket/queryG?leftTicketDTO.train_date=$date'
            + '&leftTicketDTO.from_station=$fromCode'
            + '&leftTicketDTO.to_station=$toCode'
            + '&purpose_codes=ADULT';
          fetch(u, {credentials:'include', headers:{'X-Requested-With':'XMLHttpRequest'}})
          .then(function(r){
            if (!r.ok) { window.RailPilot.onQueryResult('{"ok":false,"http":' + r.status + '}'); return null; }
            return r.json();
          }).then(function(j){
            if (j === null || j === undefined) return;
            if (!j || j.status !== true || !j.data || !Array.isArray(j.data.result)) {
              window.RailPilot.onQueryResult('{"ok":false,"bad":true}'); return;
            }
            window.RailPilot.onQueryResult(JSON.stringify({ok:true, result:j.data.result}));
          }).catch(function(){
            window.RailPilot.onQueryResult('{"ok":false,"err":1}');
          });
        })();
    """.trimIndent()

    /** Fetch the official station_name.js and hand the raw text to Kotlin. */
    val station: String = """
        (function(){
          fetch('/otn/resources/js/framework/station_name.js', {credentials:'include'})
          .then(function(r){ if(!r.ok){ window.RailPilot.onStation('{"ok":false}'); return null; } return r.text(); })
          .then(function(t){ if (t === null || t === undefined) return; window.RailPilot.onStation(JSON.stringify({ok:true, text:t})); })
          .catch(function(){ window.RailPilot.onStation('{"ok":false}'); });
        })();
    """.trimIndent()

    // ---- DOM steps of the single confirmed submission ----

    fun findTrainRow(trainNo: String): String = """
        (function(){
          try {
            var train = ${jsString(trainNo)};
            var rows = Array.prototype.slice.call(document.querySelectorAll('#queryLeftTable tr'));
            var hits = rows.filter(function(tr){
              return Array.prototype.slice.call(tr.querySelectorAll('strong, a, td'))
                .some(function(x){ return (x.textContent || '').trim() === train; });
            });
            if (hits.length !== 1) return {ok:false, n:hits.length};
            var tr = hits[0];
            var stations = Array.prototype.slice.call(tr.querySelectorAll('.cdz strong'))
              .map(function(x){ return (x.textContent || '').trim(); });
            if (!stations.length) {
              stations = Array.prototype.slice.call(tr.querySelectorAll('.start-s, .end-s'))
                .map(function(x){ return (x.textContent || '').trim(); });
            }
            return {ok:true, stations:stations};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun clickBook(trainNo: String): String = """
        (function(){
          try {
            var train = ${jsString(trainNo)};
            var rows = Array.prototype.slice.call(document.querySelectorAll('#queryLeftTable tr'));
            var hits = rows.filter(function(tr){
              return Array.prototype.slice.call(tr.querySelectorAll('strong, a, td'))
                .some(function(x){ return (x.textContent || '').trim() === train; });
            });
            if (hits.length !== 1) return {ok:false, n:hits.length};
            var links = Array.prototype.slice.call(hits[0].querySelectorAll('a'))
              .filter(function(a){ return (a.textContent || '').trim() === '预订'; });
            if (links.length !== 1) return {ok:false, links:links.length};
            links[0].click();
            return {ok:true};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun confirmHeading(): String = """
        (function(){
          try {
            var el = document.querySelector('#ticket_tit_id');
            if (!el) return {ok:false};
            return {ok:true, text:(el.innerText || el.textContent || '')};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun pickPassengers(names: List<String>): String = """
        (function(){
          try {
            var wanted = ${JSONArray(names).toString()};
            function esc(s){
              var out = '';
              for (var k = 0; k < s.length; k++) {
                var ch = s.charAt(k);
                out += ('.^$*+?()[]{}|\\'.indexOf(ch) >= 0) ? ('\\' + ch) : ch;
              }
              return out;
            }
            var box = document.querySelector('#normal_passenger_id');
            if (!box) return {ok:false, reason:'no_list'};
            var items = Array.prototype.slice.call(box.querySelectorAll('li'));
            for (var i = 0; i < wanted.length; i++) {
              var name = wanted[i];
              var rx = new RegExp('^\\s*' + esc(name) + '\\s*(?:[（(]成人[）)])?\\s*$');
              var matches = items.filter(function(li){ return rx.test((li.textContent || '').trim()); });
              if (matches.length !== 1) return {ok:false, reason:'not_unique', name:name};
              var cb = matches[0].querySelector('input[type=checkbox]');
              if (!cb) return {ok:false, reason:'no_cb', name:name};
              if (!cb.checked) cb.click();
            }
            return {ok:true};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun seatRows(seat: String): String = """
        (function(){
          try {
            var seatWanted = ${jsString(seat)};
            function esc(s){
              var out = '';
              for (var k = 0; k < s.length; k++) {
                var ch = s.charAt(k);
                out += ('.^$*+?()[]{}|\\'.indexOf(ch) >= 0) ? ('\\' + ch) : ch;
              }
              return out;
            }
            var rows = Array.prototype.slice.call(document.querySelectorAll('#ticketInfo_id tr'))
              .filter(function(tr){ return !!tr.querySelector("select[id^='seatType_']"); });
            var names = [];
            for (var r = 0; r < rows.length; r++) {
              var tr = rows[r];
              var sel = tr.querySelector("select[id^='seatType_']");
              var opts = Array.prototype.slice.call(sel.options).filter(function(o){ return !o.disabled; });
              var matches = opts.filter(function(o){
                return new RegExp('^' + esc(seatWanted) + '(?:\\s*[（(].*[）)])?$')
                  .test((o.textContent || '').trim());
              });
              if (matches.length !== 1) return {ok:false, reason:'seat_not_unique', n:rows.length};
              sel.value = matches[0].value;
              if (sel.dispatchEvent) sel.dispatchEvent(new Event('change', {bubbles:true}));
              var tt = tr.querySelector("select[id^='ticketType_'] option:checked");
              if (!tt || (tt.textContent || '').trim() !== '成人票') return {ok:false, reason:'not_adult'};
              var nm = tr.querySelector("input[id^='passenger_name_']");
              names.push(nm ? (nm.value || '').trim() : '');
            }
            return {ok:true, names:names, n:rows.length};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun clickSubmitOrder(): String = """
        (function(){
          try {
            var b = document.querySelector('#submitOrder_id');
            if (!b) return {ok:false};
            b.click();
            return {ok:true};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    /**
     * Read the final confirmation dialog. The returned text is only used for
     * an in-memory match and is NEVER written to logs (it may contain ID numbers).
     */
    fun recap(anchorName: String): String = """
        (function(){
          try {
            var dlg = document.querySelector('#checkOrderInfo');
            if (!dlg) return {ok:false};
            var visible = (dlg.offsetParent !== null) || dlg.getClientRects().length > 0;
            if (!visible) return {ok:false, pending:true};
            var anchor = ${jsString(anchorName)};
            var text = (dlg.innerText || '');
            var tables = Array.prototype.slice.call(dlg.querySelectorAll('table'))
              .filter(function(t){ return (t.innerText || '').indexOf(anchor) >= 0; });
            if (tables.length !== 1) return {ok:false, pending:false, reason:'table_not_unique'};
            var rows = Array.prototype.slice.call(tables[0].querySelectorAll('tr'))
              .filter(function(tr){ return tr.querySelectorAll('td').length > 0; });
            return {ok:true, text:text, rows:rows.length};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()

    fun clickQrSubmit(): String = """
        (function(){
          try {
            var b = document.querySelector('#qr_submit_id');
            if (!b) return {ok:false};
            b.click();
            return {ok:true};
          } catch (e) { return {ok:false, err:String(e && e.message || e)}; }
        })()
    """.trimIndent()
}
