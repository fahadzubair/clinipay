const $ = id => document.getElementById(id);
const money = c => (c / 100).toLocaleString('en-US', {style: 'currency', currency: 'USD'});
const day = d => new Date(d + 'T12:00:00').toLocaleDateString('en-US', {day: 'numeric', month: 'long', year: 'numeric'});
const words = {PAID: 'Paid', NEEDS_ATTENTION: 'Please call your clinic', CHECKING: 'Being checked', CHARGING: 'Being checked'};
const token = location.hash.slice(1);

async function call(path, body = {}) {
  const csrf = document.cookie.split('; ').find(c => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '';
  const r = await fetch('/api/pay/' + path, {method: 'POST', headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf}, body: JSON.stringify({token, ...body})});
  const data = await r.json();
  if (!r.ok) throw new Error(data.error || 'Something went wrong. Please try again');
  return data;
}
function rows(payments) {
  $('schedule').replaceChildren(...payments.map(p => {
    const tr = document.createElement('tr');
    for (const text of [day(p.dueOn), money(p.amountCents), words[p.status] ?? '']) tr.append(Object.assign(document.createElement('td'), {textContent: text}));
    return tr;
  }));
}
function show(v) {
  const planned = v.payments.length > 0;
  $('clinic').textContent = v.clinic;
  $('description').textContent = v.description;
  $('total').textContent = money(v.totalCents);
  $('choose').hidden = $('agree').hidden = planned;
  $('heading').textContent = planned ? 'You’re all set. Your payments:' : 'Your payments would be:';
  if (planned) rows(v.payments); else preview();
}
const attempt = async work => {
  $('error').textContent = '';
  try { await work(); } catch (e) { $('error').textContent = e.message; }
};
const preview = () => attempt(async () => rows(await call('preview', {payments: Number($('payments').value)})));
$('payments').onchange = preview;
$('agree').onclick = async () => {
  $('agree').disabled = true;
  await attempt(async () => show(await call('plan', {payments: Number($('payments').value), cardToken: 'tok_demo_visa'})));
  $('agree').disabled = false;
};
attempt(async () => show(await call('view')));
