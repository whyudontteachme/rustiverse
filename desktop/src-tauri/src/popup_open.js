// Rustiverse: window.open() -> tab baru di dalam profil yang sama.
//
// Kenapa script ini ada: handler on_new_window desktop menjawab Deny
// (popup dibuka sebagai tab internal baru, bukan jendela OS dan
// tidak mengganti tab lain), sehingga
// window.open() bawaan mengembalikan null ke halaman. Halaman connect
// connector muse.ai membaca null itu sebagai "popup diblokir" dan
// menampilkan "Please allow pop-ups and try again", padahal tab
// internalnya siap. Script ini mencegat window.open di frame atas,
// mengembalikan objek jendela palsu yang tidak null, dan meneruskan
// URL tujuannya ke backend lewat navigasi host penanda yang dicegat
// on_navigation (tanpa IPC/capability apa pun ke halaman ini).
// Query callback (code/state) diteruskan utuh di dalam parameter u.
//
// Pola yang ditangani: window.open(url), window.open('about:blank')
// lalu popup.location di-set belakangan (pola umum OAuth: buka dulu
// selagi masih ada user gesture, fetch URL otorisasi, baru arahkan),
// window.open() kosong, target bernama (dipakai ulang), dan
// popup.close()/closed (disinkronkan backend saat tab ditutup).
(function () {
  'use strict';
  // Hanya frame atas: iframe (mis. Ruang Muse) tidak disentuh, dan
  // navigasi penanda dari iframe tidak akan dicegat on_navigation
  // main-frame sehingga iframe-nya malah termuat halaman error.
  if (window.top !== window.self) return;
  if (window.__rustiverseOpenInstalled) return;
  Object.defineProperty(window, '__rustiverseOpenInstalled', { value: true });

  var OPEN_HOST = 'popup-open.rustiverse.invalid';
  var CLOSE_HOST = 'popup-close.rustiverse.invalid';
  var counter = 0;
  var byToken = Object.create(null);
  var byName = Object.create(null);

  function navigateMarker(marker) {
    // Navigasi main-frame ke host penanda: on_navigation backend
    // mencegat dan membatalkannya, halaman ini tidak berpindah.
    // Dipakai (bukan window.open bawaan) supaya penerusan URL yang
    // terjadi belakangan tanpa user gesture tetap sampai di semua OS.
    if (window.location && typeof window.location.assign === 'function') {
      window.location.assign(marker);
    } else {
      window.location.href = marker;
    }
  }

  function makeFake(name) {
    counter += 1;
    var token =
      'rv' +
      Date.now().toString(36) +
      counter.toString(36) +
      Math.floor(Math.random() * 0xffffffff).toString(36);
    var state = { token: token, url: 'about:blank', opened: false, closed: false };

    function forward(rawUrl) {
      if (state.closed) return false;
      var resolved;
      try {
        resolved = new URL(String(rawUrl), window.location.href);
      } catch (e) {
        return false;
      }
      if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') {
        return false;
      }
      var first = !state.opened;
      state.opened = true;
      state.url = resolved.href;
      navigateMarker(
        'https://' + OPEN_HOST + '/?t=' + encodeURIComponent(token) +
          '&f=' + (first ? '1' : '0') +
          '&u=' + encodeURIComponent(resolved.href)
      );
      return true;
    }
    state.forward = forward;

    var location = {
      assign: function (u) { forward(u); },
      replace: function (u) { forward(u); },
      reload: function () {},
      toString: function () { return state.url; }
    };
    Object.defineProperty(location, 'href', {
      get: function () { return state.url; },
      set: function (u) { forward(u); }
    });
    ['protocol', 'host', 'hostname', 'port', 'pathname', 'search', 'hash', 'origin']
      .forEach(function (key) {
        Object.defineProperty(location, key, {
          get: function () {
            try { return new URL(state.url)[key]; } catch (e) { return ''; }
          }
        });
      });

    var fake = {
      name: name || '',
      opener: window,
      closed: false,
      focus: function () {},
      blur: function () {},
      moveTo: function () {},
      resizeTo: function () {},
      postMessage: function () {},
      addEventListener: function () {},
      removeEventListener: function () {},
      dispatchEvent: function () { return true; },
      document: {
        title: '',
        write: function () {},
        writeln: function () {},
        open: function () { return this; },
        close: function () {}
      },
      close: function () {
        if (state.closed) return;
        state.closed = true;
        fake.closed = true;
        // Hanya tutup tab bila jendela palsu ini memang yang
        // membukanya; token dicek backend supaya jendela palsu lama
        // tidak menutup tab milik jendela palsu lain. Tiap
        // window.open = token + tab sendiri; location berikutnya
        // dari jendela palsu yang sama mengarahkan tab-nya sendiri.
        if (state.opened) {
          navigateMarker(
            'https://' + CLOSE_HOST + '/?t=' + encodeURIComponent(token)
          );
        }
      }
    };
    Object.defineProperty(fake, 'location', {
      get: function () { return location; },
      set: function (u) { forward(u); }
    });
    state.fake = fake;
    byToken[token] = state;
    if (name) byName[name] = state;
    return state;
  }

  // Dipanggil backend lewat eval saat tab jendela palsu ini ditutup
  // (manual, cap 8 tab, callback selesai, unduhan perantara) /
  // berpindah
  // URL, supaya popup.closed dan popup.location.href yang dibaca
  // halaman pembuka (pola polling akhir OAuth) tetap akurat.
  Object.defineProperty(window, '__rustiversePopupSync', {
    configurable: true,
    value: function (action, token, url) {
      var state = byToken[token];
      if (!state) return;
      if (action === 'closed') {
        state.closed = true;
        state.fake.closed = true;
      } else if (action === 'navigated' && url) {
        state.url = String(url);
      }
    }
  });

  window.open = function (url, target, features) {
    var name = target == null ? '' : String(target);
    if (name === '_self' || name === '_parent' || name === '_top') {
      if (url) window.location.href = String(url);
      return window;
    }
    var hasUrl = url != null && String(url) !== '' && String(url) !== 'about:blank';
    if (hasUrl) {
      // Skema non-http(s) (blob:, data:, mailto:, javascript:, ...)
      // tetap ditolak seperti sebelumnya: kembalikan null.
      var resolved;
      try {
        resolved = new URL(String(url), window.location.href);
      } catch (e) {
        return null;
      }
      if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') {
        return null;
      }
    }
    var state = name && name !== '_blank' ? byName[name] : null;
    if (!state || state.closed) {
      state = makeFake(name === '_blank' ? '' : name);
    }
    if (hasUrl) state.forward(url);
    return state.fake;
  };
})();
