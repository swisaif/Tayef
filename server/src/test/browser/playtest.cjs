// Essai de la page de test de lecture dans Chromium (ticket #175) : lancé par BrowserPlaybackTest, jamais seul.
// Arguments : adresse de base du serveur Tayef local, adresse e-mail et mot de passe de l'administrateur (fixtures),
// identifiant du film à lire, et facultatifs :
// identifiant d'une chaîne et chemin du fichier officiel de mpegts.js (paquet npm), servi à la place de jsDelivr : le
// navigateur vérifie alors l'empreinte (integrity) de la page sur ce fichier.
const { chromium } = require('playwright');

(async () => {
  const [base, email, password, movieId, liveId, mpegtsFile] = process.argv.slice(2);
  const browser = await chromium.launch();
  const context = await browser.newContext();
  const page = await context.newPage();
  const problems = [];
  page.on('console', (m) => { if (m.type() === 'error') problems.push('console: ' + m.text()); });
  page.on('pageerror', (e) => problems.push('page: ' + e.message));
  if (mpegtsFile) {
    const body = require('fs').readFileSync(mpegtsFile);
    await page.route('https://cdn.jsdelivr.net/**', (route) => route.fulfill({
      status: 200, body, contentType: 'application/javascript', headers: { 'access-control-allow-origin': '*' },
    }));
  }
  await page.goto(`${base}/test/lecture`);
  // Connexion par le formulaire de la page (cookie de session posé par le serveur), puis la page se recharge.
  await page.fill('#connexion input[name="email"]', email);
  await page.fill('#connexion input[name="password"]', 'mauvais_mot_de_passe');
  await page.click('#connexion button[type="submit"]');
  await page.waitForFunction(() => /refusé/.test(document.getElementById('message').textContent), null, { timeout: 10000 });
  console.log('REFUS ' + await page.textContent('#message'));
  await page.fill('#connexion input[name="password"]', password);
  await page.click('#connexion button[type="submit"]');
  await page.waitForSelector('button.essai', { timeout: 15000 });
  const cookies = await context.cookies();
  console.log('COOKIE ' + cookies.map((c) => `${c.name} httpOnly=${c.httpOnly} secure=${c.secure} sameSite=${c.sameSite}`).join(' '));
  await page.click(`button.essai[data-kind="movie"][data-id="${movieId}"]`);
  await page.waitForFunction(() => /→ /.test(document.getElementById('journal').textContent), null, { timeout: 25000 });
  await page.click('#avance');
  await page.waitForFunction(() => /avance au milieu en|avance : impossible/.test(document.getElementById('journal').textContent), null, { timeout: 15000 });
  if (liveId) {
    await page.check('input[name="mode"][value="mpegts"]');
    await page.click(`button.essai[data-kind="live"][data-id="${liveId}"]`);
    await page.waitForFunction(() => /→ /.test(document.getElementById('journal').textContent), null, { timeout: 25000 });
    console.log('DIRECT\n' + await page.textContent('#journal'));
  }
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: base });
  await page.click('#copier');
  await page.waitForFunction(() => /résultat copié|texte affiché/.test(document.getElementById('journal').textContent), null, { timeout: 5000 });
  const copie = await page.evaluate(() => navigator.clipboard.readText().catch(() => 'presse-papiers illisible'));
  console.log('COPIE\n' + copie);
  const capacites = await page.textContent('#capacites');
  const journal = await page.textContent('#journal');
  console.log('CAPACITES\n' + capacites + '\nJOURNAL\n' + journal + '\nPROBLEMES\n' + problems.join('\n'));
  await browser.close();
})().catch((e) => { console.log('ECHEC ' + e.message); process.exit(1); });
