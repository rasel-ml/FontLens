(function () {
  var host = location.hostname, parts = location.pathname.split('/').filter(Boolean);
  var base = 'https://github.com';
  if (/\.github\.io$/.test(host) && parts[0]) base = 'https://github.com/' + host.split('.')[0] + '/' + parts[0];
  document.querySelectorAll('[data-gh]').forEach(function (a) {
    a.href = base + a.getAttribute('data-gh');
  });
})();
