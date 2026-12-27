// Tells Halo what is on the page: its text and everything that can be pressed or filled in, with a number each.
(function () {
  function seen(e) { var r = e.getBoundingClientRect(); if (r.width < 3 || r.height < 3) return false; var s = getComputedStyle(e); return s.visibility !== 'hidden' && s.display !== 'none' && s.opacity !== '0'; }
  function words(t, n) { return (t || '').replace(/\s+/g, ' ').trim().slice(0, n); }
  function name(e) {
    var l = e.getAttribute('aria-label') || '';
    if (!l && e.labels && e.labels.length) l = e.labels[0].innerText;
    if (!l && /^(input|textarea|select)$/i.test(e.tagName)) { l = e.placeholder || e.title || ''; if (!l) { var p = e.closest('label,div,td,li,p'); l = p ? p.innerText : ''; } if (!l) l = e.name || e.id; }
    if (!l) l = e.innerText || e.value || e.title || '';
    if (!l) { var i = e.querySelector('img[alt],svg title'); if (i) l = i.getAttribute('alt') || i.textContent; }
    return words(l, 110);
  }
  document.querySelectorAll('[data-halo-n]').forEach(function (e) { e.removeAttribute('data-halo-n'); });
  var out = [], n = 0, all = document.querySelectorAll('a[href],button,input,select,textarea,summary,[role=button],[role=link],[role=checkbox],[role=radio],[role=tab],[role=menuitem],[onclick],[contenteditable=true]');
  for (var i = 0; i < all.length && n < 260; i++) {
    var e = all[i], t = e.tagName.toLowerCase(), y = (e.type || '').toLowerCase();
    if (e.classList.contains('halo-dl') || y === 'hidden' || !seen(e) && !(t === 'input' && /checkbox|radio|file/.test(y))) continue;
    var l = name(e), secret = y === 'password' || /cc-|one-time-code/.test(e.autocomplete || '') || /card.?number|cvv|cvc|security.?code|sin.?number|ssn/i.test((e.name || '') + ' ' + (e.id || '') + ' ' + l);
    if (!l && t === 'a') continue;
    n++; e.setAttribute('data-halo-n', n);
    var o = { n: n, label: l };
    if (/^(textarea)$/.test(t) || e.isContentEditable || t === 'input' && !/checkbox|radio|button|submit|image|reset|file/.test(y)) { o.kind = secret ? 'secret' : 'text box'; if (!secret) o.value = words(e.isContentEditable ? e.innerText : e.value, 200); if (e.required) o.must = 1; }
    else if (t === 'select') { o.kind = 'choice'; o.value = e.options[e.selectedIndex] ? words(e.options[e.selectedIndex].text, 60) : ''; o.options = Array.prototype.slice.call(e.options, 0, 30).map(function (x) { return words(x.text, 40); }); }
    else if (/checkbox|radio/.test(y)) { o.kind = y; o.value = e.checked ? 'on' : 'off'; }
    else if (y === 'file') o.kind = 'file box';
    else { o.kind = t === 'a' ? 'link' : 'button'; if (y === 'submit' || t === 'button' && e.form && y !== 'button') o.submit = 1; }
    out.push(o);
  }
  var main = document.querySelector('main,article,[role=main]'), text = main && main.innerText.length > 400 ? main.innerText : document.body ? document.body.innerText : '';
  return JSON.stringify({ title: document.title, url: location.href, items: out, more: all.length > i, text: text.replace(/[ \t]+/g, ' ').replace(/\n\s*\n+/g, '\n').slice(0, 24000), whole: text.length, down: Math.round(100 * (scrollY + innerHeight) / Math.max(1, document.documentElement.scrollHeight)) });
})()
