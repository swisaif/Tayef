// Essai du formulaire d'abonnement de la page de test (ticket #175), lancé par BrowserPlaybackTest. Les réponses du serveur
// à l'enregistrement et à l'état du catalogue sont simulées ici (le vrai enregistrement est essayé par les essais du serveur).
// Arguments : adresse de base, adresse e-mail et mot de passe de l'administrateur (fixtures).
const { chromium } = require('playwright');

(async () => {
  const [base, email, password] = process.argv.slice(2);
  const browser = await chromium.launch();
  const page = await (await browser.newContext()).newPage();
  page.on('console', (m) => { if (m.type() === 'error') console.log('ERREUR console: ' + m.text()); });
  page.on('pageerror', (e) => console.log('ERREUR page: ' + e.message));
  await page.goto(`${base}/test/lecture`);
  await page.fill('#connexion input[name="email"]', email);
  await page.fill('#connexion input[name="password"]', password);
  await page.click('#connexion button[type="submit"]');
  await page.waitForSelector('#abonnement', { timeout: 15000 });

  let answer = { status: 422, body: '{"error":"invalid_credentials"}' };
  const sent = [];
  await page.route('**/api/subscription', (route) => {
    sent.push(route.request().method() + ' ' + route.request().postData());
    route.fulfill({ status: answer.status, contentType: 'application/json', body: answer.body });
  });
  let statusCalls = 0;
  await page.route('**/api/me/catalog/status', (route) => {
    statusCalls++;
    route.fulfill({ status: 200, contentType: 'application/json', body: statusCalls < 2 ? '{"state":"running","liveCount":0}' : '{"state":"ok","liveCount":3}' });
  });
  await page.fill('#abonnement input[name="serverUrl"]', 'http://example.invalid:8080');
  await page.fill('#abonnement input[name="username"]', 'fixture_user');
  await page.fill('#abonnement input[name="password"]', 'fixture_password_not_real');
  await page.click('#abonnement button[type="submit"]');
  await page.waitForFunction(() => /refusés/.test(document.getElementById('message').textContent), null, { timeout: 10000 });
  console.log('REFUS ' + await page.textContent('#message'));

  answer = { status: 200, body: '{"configured":true}' };
  await page.fill('#abonnement input[name="password"]', 'fixture_password_not_real');
  const reloaded = page.waitForEvent('load', { timeout: 20000 });
  await page.click('#abonnement button[type="submit"]');
  await reloaded;
  console.log('RECHARGE après ' + statusCalls + ' lectures de l\'état');
  console.log('ENVOI ' + sent.join(' | '));
  await browser.close();
})().catch((e) => { console.log('ECHEC ' + e.message); process.exit(1); });
