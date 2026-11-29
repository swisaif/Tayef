// Page de test de lecture (ticket #175, étape 2). Lit des contenus du catalogue à travers le relais du serveur (/stream)
// et note ce qui marche dans ce navigateur. Aucune adresse du fournisseur n'est connue de cette page.
(function () {
  'use strict';
  var form = document.getElementById('connexion');
  if (form) {
    // Connexion de l'administrateur par l'API du serveur (cookie de session protégé), puis la page se recharge.
    var message = document.getElementById('message');
    form.addEventListener('submit', function (event) {
      event.preventDefault();
      message.textContent = 'Connexion…';
      fetch('/api/session', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email: form.elements.email.value, password: form.elements.password.value }),
      }).then(function (response) {
        if (response.ok) { location.reload(); return; }
        var texts = { 401: 'Adresse ou mot de passe refusé.', 403: 'Compte non actif.', 429: 'Trop d’essais : réessayer plus tard.', 503: 'Serveur occupé : réessayer.' };
        message.textContent = texts[response.status] || ('Refusé (' + response.status + ').');
      }, function () { message.textContent = 'Serveur injoignable.'; });
    });
    return;
  }
  var video = document.getElementById('video');
  var journal = document.getElementById('journal');
  var results = [];
  var current = null;
  var player = null;
  var t0 = 0;
  var timer = null;

  function now() { return Math.round(performance.now() - t0); }
  function log(text) { journal.textContent += '[' + now() + ' ms] ' + text + '\n'; }

  function capacities() {
    var list = document.getElementById('capacites');
    function add(label, value) {
      var li = document.createElement('li');
      li.textContent = label + ' : ' + (value === '' ? 'non' : value);
      list.appendChild(li);
      results.push('capacité ' + label + ' : ' + (value === '' ? 'non' : value));
    }
    add('MP4 (H.264/AAC)', video.canPlayType('video/mp4; codecs="avc1.42E01E, mp4a.40.2"'));
    add('MKV', video.canPlayType('video/x-matroska'));
    add('WebM', video.canPlayType('video/webm'));
    add('MPEG-TS', video.canPlayType('video/mp2t'));
    add('HLS natif', video.canPlayType('application/vnd.apple.mpegurl'));
    var mse = window.MediaSource || window.ManagedMediaSource;
    add('MediaSource', mse ? (window.MediaSource ? 'MediaSource' : 'ManagedMediaSource') : '');
    add('mpegts.js', window.mpegts ? (window.mpegts.isSupported() ? 'chargé, utilisable' : 'chargé, non utilisable ici') : 'non chargé');
  }

  function stop() {
    if (timer) { clearTimeout(timer); timer = null; }
    if (player) { try { player.destroy(); } catch (e) { /* rien */ } player = null; }
    video.removeAttribute('src');
    video.load();
  }

  function finish(outcome) {
    if (!current || current.done) return;
    current.done = true;
    if (timer) { clearTimeout(timer); timer = null; }
    results.push(current.label + ' : ' + outcome);
    log('→ ' + outcome);
  }

  function mode() {
    var checked = document.querySelector('input[name="mode"]:checked');
    return checked ? checked.value : 'natif';
  }

  function play(button) {
    stop();
    var kind = button.getAttribute('data-kind');
    var id = button.getAttribute('data-id');
    var ext = button.getAttribute('data-ext') || '';
    var useMpegts = kind === 'live' && mode() === 'mpegts';
    var names = { live: 'Direct', movie: 'film', episode: 'épisode' };
    current = { kind: kind, label: (names[kind] || kind) + ' ' + (ext || '?') + (kind === 'live' ? (useMpegts ? ' (mpegts.js)' : ' (natif)') : ''), done: false, seekStart: 0 };
    t0 = performance.now();
    journal.textContent = '';
    log('essai : ' + current.label);
    var url = '/stream/' + kind + '/' + encodeURIComponent(id);
    timer = setTimeout(function () { finish('pas de lecture en 20 s'); }, 20000);
    if (useMpegts) {
      if (!window.mpegts || !window.mpegts.isSupported()) { finish('mpegts.js indisponible'); return; }
      player = window.mpegts.createPlayer({ type: 'mpegts', isLive: true, url: url }, { enableWorker: false });
      player.on(window.mpegts.Events.ERROR, function (type, detail) { finish('erreur mpegts.js (' + type + ', ' + detail + ')'); });
      player.attachMediaElement(video);
      player.load();
    } else {
      video.src = url;
    }
    var started = video.play();
    if (started && started.catch) started.catch(function (e) { log('play() refusé : ' + e.name); });
  }

  video.addEventListener('loadedmetadata', function () {
    log('métadonnées : ' + video.videoWidth + '×' + video.videoHeight + ', durée ' + (isFinite(video.duration) ? Math.round(video.duration) + ' s' : 'en direct'));
  });
  video.addEventListener('playing', function () {
    if (current && !current.done) finish('lit (première image en ' + now() + ' ms, ' + video.videoWidth + '×' + video.videoHeight + ')');
  });
  video.addEventListener('waiting', function () { log('attente de données'); });
  video.addEventListener('stalled', function () { log('flux bloqué'); });
  video.addEventListener('error', function () {
    var e = video.error;
    if (current && current.done && current.seekStart === 0) return;
    finish('erreur du lecteur (code ' + (e ? e.code : '?') + ')');
  });
  video.addEventListener('seeked', function () {
    if (!current || current.seekStart === 0) return;
    var line = current.label + ' : avance au milieu en ' + Math.round(performance.now() - current.seekStart) + ' ms';
    results.push(line);
    log(line);
    current.seekStart = 0;
  });

  document.getElementById('avance').addEventListener('click', function () {
    if (!current || !isFinite(video.duration) || !video.duration) { log('avance : impossible (pas de durée connue)'); return; }
    current.seekStart = performance.now();
    video.currentTime = video.duration / 2;
    log('avance demandée');
  });
  document.getElementById('arreter').addEventListener('click', function () { stop(); log('arrêté'); });
  document.getElementById('copier').addEventListener('click', function () {
    var text = 'Navigateur : ' + navigator.userAgent + '\n' + results.join('\n');
    function fallback() { journal.textContent = text; log('texte affiché ci-dessus : le sélectionner et le copier'); }
    if (navigator.clipboard && window.isSecureContext) {
      navigator.clipboard.writeText(text).then(function () { log('résultat copié'); }, fallback);
    } else {
      fallback();
    }
  });
  Array.prototype.forEach.call(document.querySelectorAll('button.essai'), function (button) {
    button.addEventListener('click', function () { play(button); });
  });
  capacities();
})();
