const form = document.querySelector('form');
form.onsubmit = () => {
  form._csrf.value = document.cookie.split('; ').find(c => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '';
};
if (location.search === '?error') document.getElementById('error').textContent = 'Wrong username or password';
