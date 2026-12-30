const $ = id => document.getElementById(id);
const money = c => (c / 100).toLocaleString('en-US', {style: 'currency', currency: 'USD'});
const day = d => new Date(d + 'T12:00:00').toLocaleDateString('en-US', {day: 'numeric', month: 'short', year: 'numeric'});
const words = {SCHEDULED: 'Scheduled', CHARGING: 'Charging', CHECKING: 'On hold, checking', PAID: 'Paid', NEEDS_ATTENTION: 'Needs a person'};
const el = (tag, props = {}, ...kids) => { const n = Object.assign(document.createElement(tag), props); n.append(...kids); return n; };

const csrf = () => document.cookie.split('; ').find(c => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '';

async function call(path, body) {
  const r = await fetch('/api/' + path, body === undefined ? {} : {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf()}, body: JSON.stringify(body)});
  if (r.status === 401 || r.status === 403) { location = '/login.html'; throw new Error('Please sign in again'); }
  const data = await r.json();
  if (!r.ok) throw new Error(data.error || 'Something went wrong');
  return data;
}
async function act(path, body) {
  $('error').textContent = '';
  try { show(await call(path, body)); } catch (e) { $('error').textContent = e.message; }
}
function planForm(bill) {
  const pick = el('select', {ariaLabel: 'Number of payments'}, ...[2, 3, 4, 6, 12].map(n => el('option', {value: n, textContent: n + ' payments'})));
  pick.value = 3;
  const hint = el('span', {className: 'soft'});
  // Leftover cents go on the earliest payments, so the first one is always rounded up.
  pick.onchange = () => { hint.textContent = `First payment ${money(Math.ceil(bill.totalCents / pick.value))}`; };
  pick.onchange();
  const go = el('button', {className: 'main', textContent: 'Create plan'});
  go.onclick = () => act('plans', {billId: bill.id, payments: Number(pick.value), cardToken: 'tok_demo_visa'});
  return el('div', {className: 'row', style: 'justify-content:flex-start;margin-top:10px'}, pick, go, hint);
}
function show(s) {
  $('who').textContent = `${s.clinic}, signed in as ${s.signedInAs}`;
  $('today').textContent = day(s.today);
  $('next').value = s.nextResult;
  $('taken').textContent = money(s.totals.takenFromCardsCents);
  $('times').textContent = s.totals.timesCharged + (s.totals.timesCharged === 1 ? ' charge' : ' charges');
  $('recorded').textContent = money(s.totals.recordedCents);
  $('clinic').textContent = money(s.totals.clinicCents);
  const t = s.totals, unclear = s.payments.some(p => p.status === 'CHECKING');
  const same = !unclear && t.takenFromCardsCents === t.recordedCents && t.recordedCents === t.clinicCents;
  $('match').textContent = same ? 'All three match.' : 'A payment is unclear. Press “Check unclear payments”.';
  $('match').style.color = same ? 'var(--good)' : 'var(--warn)';
  $('bills').replaceChildren(...s.bills.map(b => {
    const name = el('b', {textContent: b.patient});
    const reveal = el('button', {className: 'link', textContent: 'Show name'});
    reveal.onclick = async () => { const r = await call(`bills/${b.id}/reveal`, {}); show(await call('state')); document.querySelector(`[data-bill="${b.id}"] b`).textContent = r.name; };
    const box = el('div', {className: 'bill'}, el('div', {className: 'row'},
      el('div', {}, name, ' ', reveal, el('p', {className: 'soft', textContent: b.description})),
      el('div', {textContent: `${money(b.paidCents)} of ${money(b.totalCents)} paid`})));
    box.dataset.bill = b.id;
    const pays = s.payments.filter(p => p.billId === b.id);
    box.append(pays.length ? el('table', {}, el('tbody', {}, ...pays.map(p => el('tr', {},
      el('td', {textContent: `${p.position} of ${pays.length}`}), el('td', {textContent: day(p.dueOn)}), el('td', {textContent: money(p.amountCents)}),
      el('td', {}, el('span', {className: 'tag ' + p.status, textContent: words[p.status]})))))) : planForm(b));
    return box;
  }));
  $('events').replaceChildren(...(s.events.length ? s.events.map(e => el('li', {}, el('b', {textContent: e.kind}), `${e.message} (by ${e.who})`)) : [el('li', {className: 'soft', textContent: 'Nothing yet. Create a plan to begin.'})]));
}
document.querySelectorAll('[data-post]').forEach(b => b.onclick = () => act(b.dataset.post, {}));
$('next').onchange = e => act('next-result', {result: e.target.value});
document.querySelector('form').onsubmit = e => { e.target._csrf.value = csrf(); };
act('state');
