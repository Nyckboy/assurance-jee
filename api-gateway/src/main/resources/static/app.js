// Web interface of Sinistre-Pro. Served by the gateway, it only calls the public API (/api/...), like Postman does.

const view = document.getElementById('view');
const dialog = document.getElementById('dialog');

// ---------- Helpers ----------

class Html { constructor(text) { this.text = text; } }

const escape = value => String(value ?? '').replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);

// Every inserted value is escaped, except pieces already built with html`...`.
function html(parts, ...values) {
  const write = value => Array.isArray(value) ? value.map(write).join('')
    : value instanceof Html ? value.text
    : value === false || value == null ? '' : escape(value);
  return new Html(parts.reduce((text, part, i) => text + part + (i < values.length ? write(values[i]) : ''), ''));
}

const money = value => value == null ? 'Non connu'
  : Number(value).toLocaleString('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const day = value => value ? new Date(`${value.slice(0, 10)}T12:00`).toLocaleDateString('fr-FR') : 'Non connue';
const today = () => { const d = new Date(); d.setMinutes(d.getMinutes() - d.getTimezoneOffset()); return d.toISOString().slice(0, 10); };

async function api(method, path, body, headers = {}) {
  let response;
  try {
    response = await fetch(`/api${path}`, {
      method, cache: 'no-store',
      headers: body ? { 'Content-Type': 'application/json', ...headers } : headers,
      body: body ? JSON.stringify(body) : undefined
    });
  } catch {
    throw Object.assign(new Error('La passerelle ne répond pas. Vérifiez que les applications sont démarrées.'), { status: 0 });
  }
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* not JSON: handled by the status */ }
  if (!response.ok) {
    const message = data?.message
      || (response.status >= 502 && response.status <= 504 ? 'Le service est indisponible.' : `Erreur ${response.status}`);
    throw Object.assign(new Error(french(message)), { status: response.status });
  }
  return data;
}

const get = path => api('GET', path);
const orNull = promise => promise.catch(error => { if (error.status === 404) return null; throw error; });

function toast(message, bad = false) {
  const element = document.createElement('div');
  element.className = bad ? 'toast bad' : 'toast';
  element.textContent = message;
  document.getElementById('toasts').append(element);
  setTimeout(() => element.remove(), bad ? 8000 : 4500);
}

const LABELS = {
  EN_ATTENTE_POLICE: ['Vérification de la police', 'wait'], EN_ATTENTE_PROVISION: ['Attente de la provision', 'wait'],
  DECLARE: ['Déclaré', 'info'], EN_EXPERTISE: ['En expertise', 'info'], INDEMNISE: ['Indemnisé', 'ok'],
  REFUSE: ['Refusé', 'bad'], ANNULE: ['Annulé', 'bad'],
  ACTIVE: ['Active', 'ok'], SUSPENDED: ['Suspendue', 'wait'], EXPIRED: ['Expirée', 'bad'], TERMINATED: ['Résiliée', 'bad'],
  EN_ATTENTE: ['En attente', 'wait'], CALCULEE: ['Calculée', 'info'], PAYEE: ['Payée', 'ok'], ANNULEE: ['Annulée', 'bad'],
  ACQUISE: ['Réservée', 'info'], CONSOMMEE: ['Consommée', 'ok'], LIBEREE: ['Libérée', 'wait']
};
const label = status => LABELS[status]?.[0] ?? status;
const tag = status => html`<span class="tag ${LABELS[status]?.[1]}" title="${status}">${label(status)}</span>`;

const table = (heads, rows, empty) => rows.length === 0 ? html`<p class="empty">${empty}</p>` : html`
  <div class="scroll"><table>
    <thead><tr>${heads.map(h => h.startsWith('#') ? html`<th class="num">${h.slice(1)}</th>` : html`<th>${h}</th>`)}</tr></thead>
    <tbody>${rows}</tbody>
  </table></div>`;

// The services answer in English: the usual messages are translated for the screen, the others are shown as they are.
const MESSAGES = [
  [/No matching guarantee/, 'Aucune garantie de la police ne couvre ce dommage.'],
  [/Policy is not active/, "La police n'est pas active."],
  [/Policy verification unavailable/, 'service-polices est indisponible : la garantie ne peut pas être vérifiée.'],
  [/Policy (\d+) was not found/, "La police n'existe pas."],
  [/Claim not found/, "Ce sinistre n'existe pas."],
  [/only a claim in status/, 'Le statut du sinistre a changé : cette action n\'est plus possible.'],
  [/Guarantee .*already|already .*guarantee/i, 'Cette garantie existe déjà sur la police.']
];
const french = message => MESSAGES.find(([pattern]) => pattern.test(message))?.[1] ?? message;

// ---------- Forms ----------

function openForm({ title, intro, fields, submit, danger, onSubmit }) {
  dialog.innerHTML = html`
    <form novalidate>
      <h2>${title}</h2>
      ${intro && html`<p class="sub">${intro}</p>`}
      ${fields}
      <p class="note bad form-error" role="alert"></p>
      <div class="actions">
        <button type="button" data-close>Fermer</button>
        <button class="${danger ? 'danger' : 'primary'}">${submit}</button>
      </div>
    </form>`.text;
  const form = dialog.querySelector('form');
  const error = form.querySelector('.form-error');
  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (!form.reportValidity()) return;
    const button = form.querySelector('.actions button:last-child');
    button.disabled = true;
    error.textContent = '';
    try {
      await onSubmit(Object.fromEntries(new FormData(form)));
      dialog.close();
    } catch (failure) {
      error.textContent = failure.message;
    } finally {
      button.disabled = false;
    }
  });
  dialog.showModal();
  return form;
}

dialog.addEventListener('click', event => {
  if (event.target.closest('[data-close]')) dialog.close();
});

const DAMAGES = html`<datalist id="damages">${['COLLISION', 'VOL', 'INCENDIE', 'BRIS_DE_GLACE', 'DEGAT_DES_EAUX']
  .map(d => html`<option value="${d}">`)}</datalist>`;

function policyForm() {
  openForm({
    title: 'Nouvelle police', submit: 'Créer la police',
    fields: html`<div class="fields">
      <label class="wide">Email du souscripteur<input name="souscripteurEmail" type="email" required></label>
      <label>Type de couverture<input name="typeCouverture" value="AUTO" required></label>
      <label>Date d'effet<input name="dateEffet" type="date" value="${today().slice(0, 4)}-01-01" required></label>
      <label>Montant couvert<input name="montantCouvert" type="number" min="0.01" step="0.01" value="50000" required></label>
      <label>Prime<input name="prime" type="number" min="0" step="0.01" value="600" required></label>
    </div>`,
    onSubmit: async data => {
      const policy = await api('POST', '/policies', {
        ...data, montantCouvert: Number(data.montantCouvert), prime: Number(data.prime), statut: 'ACTIVE'
      });
      toast(`Police n°${policy.id} créée. Ajoutez-lui une garantie.`);
      location.hash = `#/polices/${policy.id}`;
    }
  });
}

function guaranteeForm(policyId) {
  openForm({
    title: 'Ajouter une garantie', submit: 'Ajouter',
    fields: html`<div class="fields">
      <label class="wide">Dommage couvert<input name="libelle" list="damages" value="COLLISION" required>${DAMAGES}</label>
      <label>Plafond<input name="plafond" type="number" min="0.01" step="0.01" value="15000" required></label>
      <label>Franchise<input name="franchise" type="number" min="0" step="0.01" value="500" required></label>
    </div>`,
    onSubmit: async data => {
      await api('POST', `/policies/${policyId}/guarantees`,
        { libelle: data.libelle, plafond: Number(data.plafond), franchise: Number(data.franchise) });
      toast('Garantie ajoutée.');
      refresh();
    }
  });
}

async function claimForm(policyId) {
  let policies;
  try { policies = await get('/policies'); } catch (error) { return toast(error.message, true); }
  if (policies.length === 0) {
    toast("Créez d'abord une police.");
    return policyForm();
  }
  // One key per opened form: a double click or a second try never creates two claims.
  const key = crypto.randomUUID?.() ?? `${Date.now()}-${Math.random()}`;
  const selected = policies.find(p => p.id === policyId) ?? policies[policies.length - 1];
  const form = openForm({
    title: 'Déclarer un sinistre', submit: 'Déclarer',
    fields: html`
      <label>Police<select name="policyId">${[...policies].reverse().map(p => html`
        <option value="${p.id}" ${p.id === selected.id && new Html('selected')}>n°${p.id}, ${p.souscripteurEmail}, ${label(p.statut)}</option>`)}</select>
        <small data-cover></small></label>
      <div class="fields">
        <label>Dommage<input name="type" list="damages" value="COLLISION" required>${DAMAGES}</label>
        <label>Date du sinistre<input name="dateSinistre" type="date" max="${today()}" value="${today()}" required></label>
        <label class="wide">Montant déclaré<input name="montantDeclare" type="number" min="0.01" step="0.01" value="4200" required></label>
      </div>
      <fieldset>
        <label><input type="radio" name="mode" value="saga" checked>Asynchrone, par la saga
          <small>Accepté tout de suite (202), puis vérifié par événements Kafka</small></label>
        <label><input type="radio" name="mode" value="sync">Synchrone
          <small>La garantie est vérifiée avant la réponse (201 ou 422)</small></label>
      </fieldset>`,
    onSubmit: async data => {
      const policy = policies.find(p => p.id === Number(data.policyId));
      const claim = {
        policyId: policy.id, type: data.type, dateSinistre: data.dateSinistre, montantDeclare: Number(data.montantDeclare)
      };
      const saga = data.mode === 'saga';
      const created = await api('POST', saga ? '/claims/new' : '/claims',
        saga ? claim : { ...claim, souscripteurEmail: policy.souscripteurEmail }, { 'Idempotency-Key': `${key}-${data.mode}` });
      journal.start(created);
      toast(saga ? `Sinistre n°${created.id} reçu. La saga continue.` : `Sinistre n°${created.id} déclaré.`);
      location.hash = `#/sinistres/${created.id}`;
    }
  });
  const showCover = () => {
    const policy = policies.find(p => p.id === Number(form.elements.policyId.value));
    form.querySelector('[data-cover]').textContent = policy.guarantees.length === 0 ? 'Aucune garantie sur cette police'
      : 'Garanties : ' + policy.guarantees.map(g => `${g.libelle} (plafond ${money(g.plafond)}, franchise ${money(g.franchise)})`).join(', ');
  };
  form.elements.policyId.addEventListener('change', showCover);
  showCover();
}

function expertiseForm(claim) {
  openForm({
    title: `Expertise du sinistre n°${claim.id}`, submit: "Enregistrer l'expertise",
    intro: "L'indemnité sera calculée automatiquement à partir du montant estimé.",
    fields: html`<div class="fields">
      <label>Expert<input name="expertNom" required></label>
      <label>Date<input name="date" type="date" max="${today()}" value="${today()}" required></label>
      <label class="wide">Montant estimé<input name="montantEstime" type="number" min="0" step="0.01" value="${claim.montantDeclare}" required></label>
      <label class="wide">Avis<textarea name="avis" rows="3" maxlength="2000" required></textarea></label>
    </div>`,
    onSubmit: async data => {
      await api('POST', `/claims/${claim.id}/expertises`, { ...data, montantEstime: Number(data.montantEstime) });
      toast('Expertise enregistrée.');
      refresh();
    }
  });
}

function reasonForm(claim, action) {
  const refuse = action === 'refuse';
  openForm({
    title: refuse ? `Refuser le sinistre n°${claim.id}` : `Annuler le sinistre n°${claim.id}`,
    submit: refuse ? 'Refuser le sinistre' : 'Annuler le sinistre', danger: true,
    intro: 'La provision réservée sera rendue au fonds, et une indemnité non payée sera annulée.',
    fields: html`<label>Motif<textarea name="motif" rows="3" maxlength="500" required></textarea></label>`,
    onSubmit: async data => {
      await api('POST', `/claims/${claim.id}/${action}`, data);
      toast(refuse ? 'Sinistre refusé.' : 'Sinistre annulé.');
      refresh();
    }
  });
}

// ---------- Pages ----------

async function homePage() {
  const [policies, claims, indemnities, fund] = await Promise.allSettled(
    [get('/policies'), get('/claims'), get('/indemnities'), get('/indemnities/provisions/fund')]);
  const value = result => result.status === 'fulfilled' ? result.value : null;
  const count = result => value(result)?.length ?? 'Indisponible';
  const list = value(claims) ?? [];
  const paid = value(indemnities)?.filter(i => i.statut === 'PAYEE').reduce((sum, i) => sum + Number(i.montantCalcule), 0);
  const services = [['service-polices', policies], ['service-sinistres', claims], ['service-indemnites', indemnities]];
  const open = list.filter(c => !['INDEMNISE', 'REFUSE', 'ANNULE'].includes(c.statut)).length;

  return html`
    <div class="head"><h1>Gestion des sinistres</h1></div>
    <section class="sheet figures">
      <div><strong>${count(policies)}</strong>polices</div>
      <div><strong>${count(claims)}</strong>sinistres</div>
      <div><strong>${value(claims) ? open : 'Indisponible'}</strong>en cours</div>
      <div><strong>${paid == null ? 'Indisponible' : money(paid)}</strong>indemnités payées</div>
    </section>
    <section class="sheet">
      <div class="head"><h2>Derniers sinistres</h2><a href="#/sinistres">Tous les sinistres</a></div>
      ${claimTable([...list].reverse().slice(0, 6))}
    </section>
    <div class="cols">
      <section class="sheet"><h2>Fonds de provision</h2>${fundBlock(value(fund))}</section>
      <section class="sheet"><h2>Services</h2>
        <dl class="facts">${services.map(([name, result]) => html`<dt>${name}</dt><dd>${result.status === 'fulfilled'
          ? html`<span class="tag ok">Répond</span>` : html`<span class="tag bad">Indisponible</span>`}</dd>`)}</dl>
      </section>
    </div>`;
}

function fundBlock(fund) {
  if (!fund) return html`<p class="empty">service-indemnites ne répond pas.</p>`;
  const share = Math.max(0, Math.min(100, 100 * fund.montantDisponible / fund.montantInitial));
  return html`<p><b>${money(fund.montantDisponible)}</b> disponibles sur ${money(fund.montantInitial)}</p>
    <div class="gauge"><span style="width:${share}%"></span></div>
    <p class="sub">Chaque sinistre confirmé par la saga y réserve sa provision.</p>`;
}

const claimTable = claims => table(['Dossier', 'Dommage', 'Date', 'Police', '#Montant déclaré', 'Statut'], claims.map(c => html`
  <tr><td><a href="#/sinistres/${c.id}">Sinistre n°${c.id}</a></td><td>${c.type}</td><td>${day(c.dateSinistre)}</td>
    <td><a href="#/polices/${c.policyId}">n°${c.policyId}</a></td>
    <td class="num">${money(c.montantDeclare)}</td><td>${tag(c.statut)}</td></tr>`), 'Aucun sinistre.');

let claimFilter = '';

async function claimsPage() {
  const claims = (await get('/claims')).reverse();
  const statuses = [...new Set(claims.map(c => c.statut))];
  if (!statuses.includes(claimFilter)) claimFilter = '';
  return html`
    <div class="head"><h1>Sinistres</h1></div>
    <section class="sheet">
      <div class="head"><div class="filters" role="group" aria-label="Filtrer par statut">
        ${['', ...statuses].map(s => html`<button data-action="filter" data-id="${s}" aria-pressed="${s === claimFilter}">
          ${s ? label(s) : 'Tous'} (${s ? claims.filter(c => c.statut === s).length : claims.length})</button>`)}</div></div>
      ${claimTable(claims.filter(c => !claimFilter || c.statut === claimFilter))}
    </section>`;
}

async function policiesPage() {
  const policies = (await get('/policies')).reverse();
  return html`
    <div class="head"><h1>Polices</h1><button class="primary" data-action="new-policy">Nouvelle police</button></div>
    <section class="sheet">${table(['Police', 'Souscripteur', 'Couverture', 'Garanties', '#Prime', 'Statut'], policies.map(p => html`
      <tr><td><a href="#/polices/${p.id}">Police n°${p.id}</a></td><td>${p.souscripteurEmail}</td><td>${p.typeCouverture}</td>
        <td>${p.guarantees.map(g => g.libelle).join(', ') || 'Aucune'}</td><td class="num">${money(p.prime)}</td>
        <td>${tag(p.statut)}</td></tr>`), 'Aucune police. Créez la première.')}</section>`;
}

async function policyPage(id) {
  const [details, adjustments] = await Promise.all([get(`/policies/${id}/details`), get(`/policies/${id}/premium-adjustments`)]);
  const policy = details.police;
  current = policy;
  return html`
    <a class="back" href="#/polices">Retour aux polices</a>
    <div class="head"><div class="title"><h1>Police n°${policy.id}</h1>${tag(policy.statut)}</div>
      <div class="actions">
        <button data-action="toggle-policy">${policy.statut === 'ACTIVE' ? 'Suspendre' : 'Activer'}</button>
        <button class="primary" data-action="declare" data-id="${policy.id}">Déclarer un sinistre</button></div></div>
    ${missing(details)}
    <div class="cols">
      <section class="sheet"><h2>Contrat</h2><dl class="facts">
        <dt>Souscripteur</dt><dd>${policy.souscripteurEmail}</dd><dt>Couverture</dt><dd>${policy.typeCouverture}</dd>
        <dt>Montant couvert</dt><dd>${money(policy.montantCouvert)}</dd><dt>Prime</dt><dd>${money(policy.prime)}</dd>
        <dt>Date d'effet</dt><dd>${day(policy.dateEffet)}</dd><dt>Total indemnisé</dt><dd>${money(details.totalIndemnise)}</dd></dl></section>
      <section class="sheet"><div class="head"><h2>Garanties</h2><button data-action="guarantee" data-id="${policy.id}">Ajouter</button></div>
        ${table(['Dommage', '#Plafond', '#Franchise'], policy.guarantees.map(g => html`<tr><td>${g.libelle}</td>
          <td class="num">${money(g.plafond)}</td><td class="num">${money(g.franchise)}</td></tr>`), 'Aucune garantie : aucun sinistre ne peut être couvert.')}</section>
    </div>
    <section class="sheet"><h2>Sinistres de la police</h2>${table(['Dossier', 'Dommage', 'Date', '#Déclaré', '#Retenu', '#Indemnité', 'Statut'],
      details.sinistres.map(c => html`<tr><td><a href="#/sinistres/${c.id}">Sinistre n°${c.id}</a></td><td>${c.type}</td><td>${day(c.dateSinistre)}</td>
        <td class="num">${money(c.montantDeclare)}</td><td class="num">${c.montantRetenu == null ? '' : money(c.montantRetenu)}</td>
        <td class="num">${c.indemnite ? money(c.indemnite.montantCalcule) : ''}</td><td>${tag(c.statut)}</td></tr>`),
      details.complet ? 'Aucun sinistre.' : 'Sinistres non disponibles.')}</section>
    <section class="sheet"><h2>Évolution de la prime</h2>${table(['Sinistre', 'Virement', '#Indemnité', '#Prime avant', '#Prime après'],
      adjustments.map(a => html`<tr><td><a href="#/sinistres/${a.claimId}">n°${a.claimId}</a></td><td>${day(a.dateVirement)}</td>
        <td class="num">${money(a.montantIndemnise)}</td><td class="num">${money(a.primeAvant)}</td><td class="num">${money(a.primeApres)}</td></tr>`),
      'La prime augmente après chaque sinistre indemnisé.')}</section>`;
}

const missing = details => !details.complet && html`<p class="note">Vue partielle. ${(details.avertissements ?? []).join(' ')}</p>`;

async function indemnitiesPage() {
  const [indemnities, provisions, fund] = await Promise.all(
    [get('/indemnities'), get('/indemnities/provisions'), get('/indemnities/provisions/fund')]);
  return html`
    <div class="head"><h1>Indemnités</h1></div>
    <section class="sheet">${table(['Sinistre', '#Montant', '#Franchise', 'Virement', 'Statut', ''], indemnities.reverse().map(i => html`
      <tr><td><a href="#/sinistres/${i.claimId}">Sinistre n°${i.claimId}</a></td><td class="num">${money(i.montantCalcule)}</td>
        <td class="num">${money(i.franchiseAppliquee)}</td><td>${i.dateVirement ? day(i.dateVirement) : ''}</td><td>${tag(i.statut)}</td>
        <td class="num">${i.statut === 'CALCULEE' && html`<button data-action="pay" data-id="${i.id}">Payer</button>`}</td></tr>`),
      "Aucune indemnité. Elle est calculée après l'expertise d'un sinistre.")}</section>
    <div class="cols">
      <section class="sheet"><h2>Fonds de provision</h2>${fundBlock(fund)}</section>
      <section class="sheet"><h2>Provisions</h2>${table(['Sinistre', '#Montant', 'Statut'], provisions.filter(p => Number(p.montant) > 0).reverse().map(p => html`
        <tr><td><a href="#/sinistres/${p.claimId}">n°${p.claimId}</a></td><td class="num">${money(p.montant)}</td><td>${tag(p.statut)}</td></tr>`),
        'Aucune provision réservée.')}</section>
    </div>`;
}

// ---------- One claim ----------

// What this page saw happen, with the time elapsed since the declaration made here.
const journal = {
  claimId: null, startedAt: 0, entries: [],
  start(claim) {
    Object.assign(this, { claimId: claim.id, startedAt: performance.now(), entries: [] });
    this.add(claim.statut);
  },
  add(status) {
    if (this.entries.at(-1)?.status === status) return;
    this.entries.push({ status, after: (performance.now() - this.startedAt) / 1000 });
  }
};

function claimSteps(claim, indemnity, provision) {
  const reserved = provision && Number(provision.montant) > 0;
  const noFund = claim.statut === 'ANNULE' && claim.motifRefus?.startsWith('Fonds de provision insuffisant');
  const policyRejected = claim.statut === 'ANNULE' && !claim.souscripteurEmail;
  const saga = claim.statut.startsWith('EN_ATTENTE') || reserved || noFund || policyRejected;
  const ended = ['ANNULE', 'REFUSE'].includes(claim.statut);
  const assessed = claim.montantRetenu != null;
  const confirmed = !claim.statut.startsWith('EN_ATTENTE') && !noFund && !policyRejected;
  const step = (title, service, event, state, text) => ({ title, service, event, state, text });
  const steps = [];

  if (saga) {
    steps.push(step('Sinistre reçu', 'service-sinistres', 'sinistre.cree', 'done'));
    steps.push(step(policyRejected ? 'Police refusée' : 'Police vérifiée', 'service-polices', policyRejected ? 'sinistre.police.refusee' : 'sinistre.police.validee',
      policyRejected ? 'failed' : claim.statut === 'EN_ATTENTE_POLICE' ? 'now' : 'done'));
    const released = reserved && provision.statut === 'LIBEREE';
    steps.push(step(noFund ? 'Provision refusée' : released ? 'Provision rendue' : 'Provision réservée', 'service-indemnites',
      noFund ? 'sinistre.provision.refusee' : released ? 'sinistre.annule' : 'sinistre.provision.reservee',
      policyRejected ? 'skipped' : noFund ? 'failed' : released ? 'undone' : reserved ? 'done'
        : claim.statut === 'EN_ATTENTE_PROVISION' ? 'now' : 'todo', reserved ? money(provision.montant) : ''));
    steps.push(step('Sinistre confirmé', 'service-sinistres', 'sinistre.confirme', confirmed ? 'done' : 'todo'));
  } else {
    steps.push(step('Sinistre déclaré', 'service-sinistres', 'claim-declared', 'done'));
  }
  steps.push(step('Expertise', 'service-sinistres', 'expertise-completed', assessed ? 'done' : 'todo',
    assessed ? money(claim.montantRetenu) : ''));
  steps.push(step('Indemnité calculée', 'service-indemnites', '',
    indemnity?.statut === 'ANNULEE' ? 'undone' : indemnity ? 'done' : claim.statut === 'EN_EXPERTISE' ? 'now' : 'todo',
    indemnity ? money(indemnity.montantCalcule) : ''));
  steps.push(step('Indemnité payée', 'service-indemnites', 'indemnity-paid',
    claim.statut === 'INDEMNISE' ? 'done' : indemnity?.statut === 'PAYEE' ? 'now' : 'todo'));
  // A closed claim goes no further: the steps it never reached are not shown.
  return ended ? steps.filter(s => s.state !== 'todo' && s.state !== 'skipped') : steps;
}

const STATES = { done: 'fait', now: 'en cours', todo: 'à venir', failed: 'refusé', undone: 'annulé par compensation' };

async function claimPage(id) {
  const details = await get(`/claims/${id}/details`);
  const claim = details.sinistre;
  // The claim stays readable when service-indemnites is down.
  let indemnity = null, provision = null, partial = false;
  try {
    [indemnity, provision] = await Promise.all([
      get(`/indemnities?claimIds=${id}`).then(list => list[0] ?? null), orNull(get(`/indemnities/provisions/claims/${id}`))]);
  } catch { partial = true; }
  current = claim;
  if (journal.claimId === claim.id) journal.add(claim.statut);

  const waiting = claim.statut.startsWith('EN_ATTENTE');
  const settling = (claim.statut === 'EN_EXPERTISE' && (!indemnity || indemnity.statut === 'PAYEE'))
    || (['ANNULE', 'REFUSE'].includes(claim.statut) && (provision?.statut === 'ACQUISE' || indemnity?.statut === 'CALCULEE'));
  if (waiting || settling || partial || !details.complet) again(waiting ? 400 : 1500);

  const payable = claim.statut === 'EN_EXPERTISE' && indemnity?.statut === 'CALCULEE';
  return html`
    <a class="back" href="#/sinistres">Retour aux sinistres</a>
    <div class="head"><div class="title"><h1>Sinistre n°${claim.id}</h1>${tag(claim.statut)}</div>
      <div class="actions">
        ${['EN_ATTENTE_PROVISION', 'DECLARE'].includes(claim.statut) && html`<button class="danger" data-action="cancel">Annuler le sinistre</button>`}
        ${claim.statut === 'DECLARE' && html`<button class="primary" data-action="expertise">Ajouter une expertise</button>`}
        ${claim.statut === 'EN_EXPERTISE' && indemnity?.statut !== 'PAYEE' && html`<button class="danger" data-action="refuse">Refuser</button>`}
        ${payable && html`<button class="primary" data-action="pay" data-id="${indemnity.id}">Payer ${money(indemnity.montantCalcule)}</button>`}
      </div></div>
    ${claim.motifRefus && html`<p class="note bad">Motif : ${french(claim.motifRefus)}</p>`}
    ${partial && html`<p class="note">Vue partielle. service-indemnites est indisponible : indemnité et provision non incluses.</p>`}
    ${missing(details)}
    <section class="sheet"><h2>Parcours du dossier</h2>
      <ol class="path">${claimSteps(claim, indemnity, provision).map(s => html`<li class="${s.state}"><span class="mark"></span>
        <b>${s.title}</b>${s.text && html`<span>${s.text}</span>`}
        <small>${s.service}<br>${s.event && html`<code>${s.event.split(/(?<=[.-])/).map(part => html`${part}<wbr>`)}</code><br>`}${STATES[s.state]}</small></li>`)}</ol></section>
    <div class="cols">
      <section class="sheet"><h2>Déclaration</h2><dl class="facts">
        <dt>Dommage</dt><dd>${claim.type}</dd><dt>Date du sinistre</dt><dd>${day(claim.dateSinistre)}</dd>
        <dt>Montant déclaré</dt><dd>${money(claim.montantDeclare)}</dd>
        <dt>Assuré</dt><dd>${claim.souscripteurEmail ?? 'Pas encore connu'}</dd>
        <dt>Police</dt><dd><a href="#/polices/${claim.policyId}">n°${claim.policyId}</a> ${details.police && tag(details.police.statut)}</dd></dl></section>
      <section class="sheet"><h2>Règlement</h2><dl class="facts">
        <dt>Montant retenu</dt><dd>${claim.montantRetenu == null ? 'Après expertise' : money(claim.montantRetenu)}</dd>
        <dt>Franchise</dt><dd>${indemnity ? money(indemnity.franchiseAppliquee) : 'Après calcul'}</dd>
        <dt>Indemnité</dt><dd>${indemnity ? html`${money(indemnity.montantCalcule)} ${tag(indemnity.statut)}` : 'Après calcul'}</dd>
        <dt>Virement</dt><dd>${indemnity?.dateVirement ? day(indemnity.dateVirement) : 'Pas encore'}</dd>
        <dt>Provision</dt><dd>${provision && Number(provision.montant) > 0 ? html`${money(provision.montant)} ${tag(provision.statut)}` : 'Aucune'}</dd></dl></section>
      ${journal.claimId === claim.id && journal.entries.length > 1 && html`<section class="sheet"><h2>Statuts observés depuis la déclaration</h2>
        <ol class="journal">${journal.entries.map(e => html`<li><time>+${e.after.toFixed(1).replace('.', ',')} s</time><span>${tag(e.status)}</span></li>`)}</ol></section>`}
    </div>
    ${details.expertises.length > 0 && html`<section class="sheet"><h2>Expertise</h2>${table(['Expert', 'Date', 'Avis', '#Montant estimé'],
      details.expertises.map(e => html`<tr><td>${e.expertNom}</td><td>${day(e.date)}</td><td>${e.avis}</td><td class="num">${money(e.montantEstime)}</td></tr>`), '')}</section>`}`;
}

// ---------- Navigation ----------

const ROUTES = [
  [/^#\/sinistres\/(\d+)$/, 'sinistres', claimPage], [/^#\/sinistres$/, 'sinistres', claimsPage],
  [/^#\/polices\/(\d+)$/, 'polices', policyPage], [/^#\/polices$/, 'polices', policiesPage],
  [/^#\/indemnites$/, 'indemnites', indemnitiesPage], [/^/, 'accueil', homePage]
];

let current = null;   // the claim or policy on screen, used by its buttons
let timer = null;
let ticket = 0;       // a slow answer of a page already left is ignored
let shown = '';

const again = delay => { clearTimeout(timer); timer = setTimeout(refresh, delay); };

async function refresh() {
  clearTimeout(timer);
  const mine = ++ticket;
  const hash = location.hash || '#/';
  const [pattern, section, page] = ROUTES.find(([p]) => p.test(hash));
  document.querySelectorAll('[data-nav]').forEach(link =>
    link.dataset.nav === section ? link.setAttribute('aria-current', 'page') : link.removeAttribute('aria-current'));
  let content;
  try {
    content = await page(hash.match(pattern)[1]);
  } catch (error) {
    content = html`<h1>Page indisponible</h1><p class="note bad">${error.message}</p><div><button data-action="retry">Réessayer</button></div>`;
  }
  if (mine !== ticket) return;
  // Unchanged content is left alone, so a page that refreshes itself keeps its scroll, focus and animation.
  if (content.text !== refresh.last || hash !== shown) view.innerHTML = refresh.last = content.text;
  if (hash !== shown) { shown = hash; window.scrollTo(0, 0); view.focus({ preventScroll: true }); }
}

const ACTIONS = {
  'declare': id => claimForm(id || (location.hash.startsWith('#/polices/') ? current?.id : undefined)),
  'new-policy': policyForm,
  'guarantee': guaranteeForm,
  'expertise': () => expertiseForm(current),
  'cancel': () => reasonForm(current, 'cancel'),
  'refuse': () => reasonForm(current, 'refuse'),
  'filter': (id, button) => { claimFilter = button.dataset.id; return refresh(); },
  'retry': refresh,
  'pay': async id => {
    await api('POST', `/indemnities/${id}/pay`);
    toast("Indemnité payée. Le sinistre et la prime se mettent à jour.");
    await refresh();
  },
  'toggle-policy': async () => {
    const { id, guarantees, ...policy } = current;
    await api('PUT', `/policies/${id}`, { ...policy, statut: policy.statut === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE' });
    toast('Statut de la police modifié.');
    await refresh();
  }
};

document.addEventListener('click', async event => {
  const button = event.target.closest('[data-action]');
  if (!button) return;
  button.disabled = true;
  try { await ACTIONS[button.dataset.action](Number(button.dataset.id) || undefined, button); }
  catch (error) { toast(error.message, true); }
  finally { button.disabled = false; }
});

window.addEventListener('hashchange', refresh);
refresh();
