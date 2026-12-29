package glucowatch.core

import kotlinx.serialization.json.JsonPrimitive

/**
 * Fills a saved login on the provider's own sign-in page in the export portal. It never submits: the person presses
 * sign in and solves any captcha. Values are JSON strings, so no character of a password can leave its string.
 *
 * Each field is filled once, so a person who empties or changes it keeps what they typed. A page that sets a new
 * password (two password fields, or one marked as new) is left alone.
 */
object PortalLoginFill {
    /** The script answers true when it wrote something. It checks the page's address itself: the page may have moved on. */
    fun script(username: String, password: String, domains: List<String>): String {
        val hosts = domains.joinToString(",", "[", "]") { JsonPrimitive(it).toString() }
        return """
            (function() {
              var user = ${JsonPrimitive(username)}, pass = ${JsonPrimitive(password)}, hosts = $hosts;
              var host = location.hostname.toLowerCase();
              if (location.protocol !== 'https:' || !hosts.some(function(d) { return host === d || host.endsWith('.' + d); })) return false;
              function usable(el) {
                if (el.disabled || el.readOnly) return false;
                var style = getComputedStyle(el), box = el.getBoundingClientRect();
                return style.display !== 'none' && style.visibility !== 'hidden' && box.width > 0 && box.height > 0;
              }
              function all(selector) { return Array.prototype.filter.call(document.querySelectorAll(selector), usable); }
              function write(el, value) {
                if (!el || el.glucoFilled || el.value) return false;
                el.glucoFilled = true;
                Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, value);
                el.dispatchEvent(new Event('input', {bubbles: true}));
                el.dispatchEvent(new Event('change', {bubbles: true}));
                return true;
              }
              var secrets = all('input[type="password"]');
              if (secrets.length > 1 || secrets.some(function(el) { return el.autocomplete === 'new-password'; })) return false;
              var names = all('input#username, input[name="username" i], input[autocomplete="username"]');
              var wroteName = write(names[0], user), wroteSecret = write(secrets[0], pass);
              return wroteName || wroteSecret;
            })();
        """.trimIndent()
    }
}
