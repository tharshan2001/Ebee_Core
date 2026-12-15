package com.ebee.notification.preference;

import org.springframework.web.util.HtmlUtils;

import java.util.List;

/** The small web pages behind the preference links. Plain HTML so they open in any mail app's browser. */
final class PreferencePage {

    private PreferencePage() { }

    private static final String STYLE = "<style>"
            + "body{margin:0;font-family:-apple-system,Segoe UI,Roboto,Arial,sans-serif;background:#F2F3F5;color:#2a2a2e}"
            + ".c{max-width:440px;margin:0 auto;background:#fff;min-height:100vh;border-top:8px solid #FFC107;padding:22px 20px 40px}"
            + "h1{font-size:22px;margin:6px 0}p{line-height:22px;color:#5f5f66;margin:6px 0}"
            + ".row{padding:14px 0;border-bottom:1px solid #e6e7eb}.t{font-weight:600;color:#1C1C1E}.d{font-size:14px;color:#5f5f66;margin:2px 0 10px}"
            + ".s{display:flex;gap:10px;flex-wrap:wrap}"
            + "label{display:flex;align-items:center;gap:10px;border:1px solid #e6e7eb;border-radius:12px;padding:0 14px;min-height:44px;cursor:pointer}"
            + "input{width:20px;height:20px;accent-color:#FFC107}"
            + "button{font:inherit;font-weight:700;border:0;border-radius:24px;background:#FFC107;color:#1C1C1E;padding:14px 22px;min-height:44px;cursor:pointer;margin-top:16px}"
            + ".lock{font-size:14px;color:#5f5f66;margin-top:22px}"
            + "#toast{position:fixed;left:50%;bottom:20px;transform:translateX(-50%);background:#1C1C1E;color:#fff;border-radius:99px;padding:10px 18px;opacity:0;transition:.2s}"
            + "</style>";

    private static String shell(String body, String script) {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"><title>Ebee</title>" + STYLE
                + "</head><body><div class=\"c\">" + body + "</div><div id=\"toast\" role=\"status\"></div>"
                + (script.isEmpty() ? "" : "<script>" + script + "</script>") + "</body></html>";
    }

    /** {@code safeText} must already be escaped. */
    static String message(String safeText, String extra) {
        return shell("<h1>Ebee</h1><p>" + safeText + "</p>" + extra, "");
    }

    static String render(String token, String contact, List<PreferenceService.Setting> settings) {
        StringBuilder b = new StringBuilder("<h1>What we send you</h1><p>Choose how you hear from us.</p>");
        if (!contact.isEmpty()) {
            b.append("<p style=\"font-size:13px\">For ").append(HtmlUtils.htmlEscape(contact)).append("</p>");
        }
        for (PreferenceService.Setting s : settings) {
            PreferenceCategory c = s.category();
            b.append("<div class=\"row\"><div class=\"t\">").append(HtmlUtils.htmlEscape(c.label())).append("</div><div class=\"d\">")
                    .append(HtmlUtils.htmlEscape(c.description())).append("</div><div class=\"s\">")
                    .append(box(c, "EMAIL", "Email", s.email()));
            if (c.smsAvailable()) {
                b.append(box(c, "SMS", "Text", s.sms()));
            }
            b.append("</div></div>");
        }
        b.append("<p class=\"lock\">Messages about your account security, and about an order you placed, always reach you.</p>");
        String script = "const T=" + quote(token) + ";const toast=document.getElementById('toast');"
                + "document.querySelectorAll('input[data-c]').forEach(function(i){i.addEventListener('change',function(){"
                + "fetch('/api/preferences/'+T+'/set',{method:'POST',headers:{'Content-Type':'application/json'},"
                + "body:JSON.stringify({category:i.dataset.c,channel:i.dataset.ch,on:i.checked})}).then(function(r){"
                + "if(!r.ok){i.checked=!i.checked;}toast.textContent=r.ok?'Saved':'Could not save. Try again.';"
                + "toast.style.opacity=1;setTimeout(function(){toast.style.opacity=0},1400);});});});";
        return shell(b.toString(), script);
    }

    static String stopped(String token, String offersCategory) {
        String body = "<h1>You won’t get offers any more</h1><p>We’ll still send messages about your orders and your account.</p>"
                + "<button id=\"undo\">Undo, send me offers again</button>"
                + "<p><a href=\"/api/preferences/" + token + "\" style=\"color:#1C1C1E\">Choose other messages</a></p>";
        String script = "document.getElementById('undo').onclick=function(){fetch('/api/preferences/" + token + "/set',"
                + "{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({category:'" + offersCategory
                + "',channel:'EMAIL',on:true})}).then(function(r){document.querySelector('h1').textContent="
                + "r.ok?'Offers are back on':'Could not undo. Try again.';});};";
        return shell(body, script);
    }

    private static String box(PreferenceCategory c, String channel, String label, boolean on) {
        return "<label><input type=\"checkbox\" data-c=\"" + c.name() + "\" data-ch=\"" + channel + "\"" + (on ? " checked" : "")
                + "> " + label + "</label>";
    }

    private static String quote(String s) {
        return "'" + s.replaceAll("[^A-Za-z0-9._-]", "") + "'";
    }
}
