package glucowatch.core

import kotlinx.serialization.json.JsonPrimitive

/**
 * Fills the saved Dexcom login on Dexcom's own sign-in in the export portal (D55). It never submits: the person presses
 * Next and Log in and solves any captcha. Values are JSON strings, so no character of a password can leave its string.
 *
 * Only two steps are known, and any other page is left to the person:
 * - the name: the field beside the choice "Email or username", while that is chosen and no password is asked;
 * - the password: the one password field of the page that shows the account's name, and only when that is the saved
 *   one. With another account the person types the password, and one filled before the name was changed is taken out.
 *
 * A field the person typed in or emptied is theirs and is not filled again. One the page itself empties is: Dexcom's
 * page resets its name field just after showing it. It is tried a few times and no more.
 */
object PortalLoginFill {
    /** The script answers true when a field holds what an earlier run wrote. It checks the page's address itself: the page may have moved on. */
    fun script(username: String, password: String, origins: Set<String>): String {
        val known = origins.joinToString(",", "[", "]") { JsonPrimitive(it).toString() }
        return """
            (function() {
              var user = ${JsonPrimitive(username.trim())}, pass = ${JsonPrimitive(password)}, origins = $known;
              if (window.top !== window || origins.indexOf(location.origin) < 0) return false;
              function usable(el) {
                if (!el || el.disabled || el.readOnly) return false;
                var style = getComputedStyle(el), box = el.getBoundingClientRect();
                return style.display !== 'none' && style.visibility !== 'hidden' && box.width > 0 && box.height > 0;
              }
              function set(el, value) {
                Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, value);
                el.dispatchEvent(new Event('input', {bubbles: true}));
                el.dispatchEvent(new Event('change', {bubbles: true}));
              }
              function write(el, value) {
                if (!el.glucoSeen) { el.glucoSeen = true; el.addEventListener('input', function(e) { if (e.isTrusted) el.glucoTouched = true; }); }
                if (el.value) return !!el.glucoTries && el.value === value;
                if (el.glucoTouched || el.glucoTries >= 5) return false;
                el.glucoTries = (el.glucoTries || 0) + 1;
                set(el, value);
                return false;
              }
              var secrets = Array.prototype.filter.call(document.querySelectorAll('input[type="password"]'), usable);
              var name = document.getElementById('email-input'), chosen = document.getElementById('mat-radio-email-button-input');
              if (secrets.length === 0) return usable(name) && name.type !== 'tel' && !!chosen && chosen.checked ? write(name, user) : false;
              var secret = secrets[0], account = document.getElementById('usernameLogin');
              if (secrets.length > 1 || secret.id !== 'password' || secret.autocomplete === 'new-password' || !account) return false;
              if (account.value.trim().toLowerCase() === user.toLowerCase()) return write(secret, pass);
              if (secret.glucoTries && !secret.glucoTouched && secret.value === pass) set(secret, '');
              return false;
            })();
        """.trimIndent()
    }
}
