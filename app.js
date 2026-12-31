/* Локальные часы устройства. Для теста есть отдельная монотонная шкала.
   Никакие файлы и показания часов с устройства не отправляются. */
(() => {
  'use strict';

  // Совпадает с Schedule.java в Android-версии. Все интервалы в миллисекундах.
  const cues = [
    { title: 'Первый удар часов', start: '23:54:17', lead: 343000, film: 342721 },
    { title: '«Дамы и господа…»', start: '23:53:58', lead: 362000, film: 362021 },
    { title: '«С Новым…»', start: '23:53:55', lead: 365000, film: 364755 },
    { title: '00:00 в кадре', start: '23:54:16', lead: 344000, film: 343750 }
  ];
  const BEFORE = 10000, AFTER = 6000, DAY = 86400000;
  const byId = id => document.getElementById(id);
  const video = byId('video'), home = byId('home'), player = byId('player');
  const choices = [...document.querySelectorAll('input[name="slot"]')];
  const arm = byId('arm'), watch = byId('watch'), test = byId('test');
  const input = byId('file'), expand = byId('expand');
  const calendar = new Intl.DateTimeFormat('ru-RU', {
    weekday: 'long', month: 'long', day: 'numeric', year: 'numeric'
  });

  function put(element, value) {
    if (element.textContent !== value) element.textContent = value;
  }
  function text(id, value) { put(byId(id), value); }
  function label(button, value) { put(button.querySelector('[data-label]') || button, value); }
  const pad = n => String(n).padStart(2, '0');
  function hms(seconds) {
    return [Math.floor(seconds / 3600) % 24, Math.floor(seconds / 60) % 60, seconds % 60]
      .map(pad).join(':');
  }
  function countdown(ms) {
    const whole = Math.max(0, Math.ceil(ms / 1000));
    const days = Math.floor(whole / 86400);
    return (days ? days + ' д. ' : '') + hms(whole);
  }
  function stamp(ms) {
    const t = Math.max(0, Math.round(ms));
    return pad(Math.floor(t / 60000)) + ':' + pad(Math.floor(t / 1000) % 60)
      + ',' + String(t % 1000).padStart(3, '0');
  }
  function zone(date) {
    const offset = -date.getTimezoneOffset(), n = Math.abs(offset);
    return 'UTC' + (offset < 0 ? '−' : '+') + Math.floor(n / 60)
      + (n % 60 ? ':' + pad(n % 60) : '');
  }

  // Сохраняем прошедшую полночь, пока можно догнать показ.
  function midnight(date) {
    const year = date.getFullYear();
    const previous = new Date(year, 0, 1).getTime();
    return date.getTime() < previous + 15 * 60000 ? previous : new Date(year + 1, 0, 1).getTime();
  }
  // Небольшую разницу между временем старта и точной меткой распределяем
  // по первой минуте фильма, не меняя расписание начала.
  function mediaAt(elapsed, cue) {
    const fraction = Math.min(1, Math.max(0, elapsed / 60000));
    return elapsed + Math.round((cue.film - cue.lead) * fraction);
  }

  let mode = 'home', epoch = 0, timeout;
  let cue = cues[Number(choices.find(item => item.checked)?.value)] || cues[0];
  let newYear, start, duration = 0;
  let sourceURL = '', fileName = '', mediaError = '';
  let backgroundPause = false, autoSeek = false;
  let testStart = null, testDone = false, measured = false, lastTestPaint = -Infinity;
  let lastTune = -Infinity, lastSeek = -Infinity;
  let wakeLock = null, wakePending = false;
  const waiting = () => mode === 'arming' || mode === 'armed';
  const viewing = () => mode === 'test' || mode === 'live' || mode === 'watch';
  const ready = () => duration > 0 && !mediaError;
  const includesCue = () => duration >= cue.film + AFTER;
  const elapsedFilm = now => mediaAt(now - start, cue);

  function wakeNeeded() {
    return !document.hidden && (waiting() || (viewing() && !testDone && !video.paused));
  }
  async function wake() {
    if (!wakeNeeded()) {
      if (wakeLock) {
        const old = wakeLock;
        wakeLock = null;
        old.release().catch(() => {});
      }
      return;
    }
    if (!navigator.wakeLock || wakePending || wakeLock) return;
    wakePending = true;
    try {
      const token = await navigator.wakeLock.request('screen');
      token.addEventListener('release', () => { if (wakeLock === token) wakeLock = null; });
      if (wakeNeeded()) wakeLock = token;
      else await token.release();
    } catch { /* Системный режим экономии заряда может запретить запрос. */ }
    finally { wakePending = false; }
  }

  function render(now) {
    const date = new Date(now);
    if (!viewing()) {
      newYear = midnight(date);
      start = newYear - cue.lead;
    }
    const local = [date.getHours(), date.getMinutes(), date.getSeconds()].map(pad).join(':');
    const left = newYear - now;
    if (viewing()) {
      text('playerClock', local);
      text('playerYear', left > 0 ? 'До Нового года  ' + countdown(left) : 'С Новым годом!');
      return;
    }
    const day = calendar.format(date).replace(/\s*г\.$/, '');
    text('date', day[0].toUpperCase() + day.slice(1));
    text('clock', local);
    text('source', 'Время устройства · ' + zone(date));
    text('toFilm', countdown(start - now));
    text('toYear', countdown(left));
    document.body.dataset.days = String(left > DAY - 1000);
    document.body.dataset.armed = String(waiting());

    choices.forEach(choice => { choice.disabled = waiting(); });
    input.disabled = waiting();
    watch.disabled = waiting() || !ready();
    test.disabled = waiting() || !ready() || !includesCue();
    arm.disabled = !waiting() && (!ready() || !includesCue());
    label(arm, waiting() ? 'Отменить автостарт' :
      now < start ? 'Включить автостарт' :
      elapsedFilm(now) < duration ? 'Догнать с ' + stamp(elapsedFilm(now)).slice(0, 5) : 'Смотреть сначала');
    if (waiting()) {
      const message = mode === 'arming' ? 'Готовим видео…' : 'Старт в ' + cue.start
        + '. Не закрывайте вкладку и не блокируйте экран.';
      text('status', message);
    }
    byId('fileRow').hidden = !(mediaError || sourceURL);
    text('mediaStatus', mediaError || fileName);
  }

  function rate(value) {
    if (Math.abs(video.playbackRate - value) < 0.0004) return;
    try { video.playbackRate = value; } catch { /* Ограничение браузера. */ }
  }
  function seek(ms) {
    autoSeek = true;
    lastSeek = performance.now();
    video.currentTime = Math.max(0, Math.min(ms, duration - 1)) / 1000;
    if (!video.seeking) autoSeek = false;
  }
  function homeScreen(message = '') {
    epoch++;
    mode = 'home';
    testStart = null;
    testDone = measured = autoSeek = backgroundPause = false;
    video.pause();
    rate(1);
    video.controls = false;
    if (document.fullscreenElement === player) document.exitFullscreen().catch(() => {});
    player.hidden = true;
    home.hidden = false;
    byId('trial').hidden = true;
    text('status', message);
    wake();
    tick();
  }
  function failedMedia() {
    duration = 0;
    mediaError = sourceURL
      ? 'Этот файл не открылся. Выберите другой MP4.'
      : 'Выберите файл мультфильма на устройстве.';
    homeScreen();
  }
  function loaded() {
    if (!Number.isFinite(video.duration) || !video.duration || video.error) return;
    duration = video.duration * 1000;
    mediaError = '';
    if (!viewing() && !waiting()) {
      text('status', includesCue() ? '' : 'Для этого момента нужен более длинный файл.');
    }
    tick();
  }
  function chooseFile() {
    const file = input.files[0];
    if (!file || mode !== 'home') return;
    duration = 0;
    mediaError = '';
    fileName = file.name;
    video.pause();
    if (sourceURL) URL.revokeObjectURL(sourceURL);
    sourceURL = URL.createObjectURL(file);
    video.src = sourceURL;
    input.value = '';
    video.load();
    text('status', 'Загружаем видео…');
    tick();
  }
  function playbackError(err, session) {
    if (session !== epoch || !viewing() && !waiting()) return;
    if (err?.name === 'AbortError' && (backgroundPause || testDone)) return;
    if (err?.name === 'NotSupportedError' || video.error) return failedMedia();
    homeScreen('Браузер заблокировал воспроизведение. Нажмите кнопку запуска ещё раз.');
  }
  function playNow() {
    const session = epoch;
    // Вызов выполняется в обработчике нажатия, без ожидания загрузки и Wake Lock.
    try { Promise.resolve(video.play()).catch(err => playbackError(err, session)); }
    catch (err) { playbackError(err, session); }
  }
  function schedule() {
    if (waiting()) return homeScreen('Автостарт отменён.');
    if (mode !== 'home' || !ready() || !includesCue()) return;
    const now = Date.now();
    render(now);
    if (now >= start) return show(elapsedFilm(now) < duration ? 'live' : 'watch');
    const session = ++epoch;
    mode = 'arming';
    video.preload = 'auto';
    seek(0);
    // Воспроизведение со звуком разрешают не все браузеры. Запрашиваем его
    // на том же элементе сразу при нажатии, при отказе не обещаем автостарт.
    function armed() {
      if (session !== epoch || mode !== 'arming') return;
      mode = 'armed';
      video.pause();
      seek(0);
      tick();
    }
    try { Promise.resolve(video.play()).then(armed, err => playbackError(err, session)); }
    catch (err) { playbackError(err, session); }
    window.setTimeout(() => {
      if (epoch === session && mode === 'arming') {
        homeScreen('Не удалось подготовить показ. Проверьте подключение и повторите запуск.');
      }
    }, 15000);
    tick();
    wake();
  }
  function show(next) {
    if (!ready() || (viewing() && !(next === 'test' && testDone))) return;
    const now = Date.now();
    render(now);
    if (next === 'live' && elapsedFilm(now) >= duration) {
      return homeScreen('Этот показ уже завершён. Можно посмотреть фильм с начала.');
    }
    epoch++;
    mode = next;
    testStart = null;
    testDone = measured = backgroundPause = false;
    lastTune = lastTestPaint = -Infinity;
    home.hidden = true;
    player.hidden = false;
    player.dataset.mode = mode;
    const trying = mode === 'test';
    byId('trial').hidden = !trying;
    video.controls = !trying;
    if (trying) {
      text('testClock', '23:59:50');
      text('testHint', 'Подготовка видео…');
      text('testCue', cue.title);
      text('testTarget', stamp(cue.film));
      text('testPosition', '—');
      text('testResult', 'Часы теста идут независимо от видео.');
      byId('testProgress').value = 0;
      byId('repeat').disabled = true;
    }
    const position = trying ? cue.film - BEFORE : mode === 'live' ? elapsedFilm(now) : 0;
    rate(mode === 'live' && now - start < 60000 ? 1 + (cue.film - cue.lead) / 60000 : 1);
    seek(position);
    playNow();
    tick();
    wake();
    if (viewing()) byId('exit').focus({ preventScroll: true });
  }
  // Вне режима теста плеер подстраивается только во время автоматического
  // показа. Ручная перемотка переводит его в обычный режим просмотра.
  function tune(expected, clock, baseRate = 1) {
    if (video.paused || video.seeking || video.readyState < 2 || clock - lastTune < 220) return;
    lastTune = clock;
    const drift = expected - video.currentTime * 1000;
    const remaining = cue.film - expected;
    if (remaining < -700) return rate(1);
    if (remaining < 260) return;
    if (Math.abs(drift) > 600 && clock - lastSeek > 2500) {
      rate(1);
      seek(expected);
      return;
    }
    const fine = remaining < 30000;
    const horizon = fine ? Math.max(800, Math.min(1750, remaining)) : 4000;
    const adjustment = Math.abs(drift) < (fine ? 5 : 16) ? 0 : drift / horizon;
    rate(baseRate + Math.max(-0.018, Math.min(0.018, adjustment)));
  }

  function endTest(interrupted) {
    if (mode !== 'test' || testDone) return;
    testDone = true;
    video.pause();
    rate(1);
    wake();
    byId('repeat').disabled = false;
    if (interrupted) {
      text('testHint', 'Тест прерван');
      text('testResult', 'Повторите тест, оставив вкладку открытой.');
      return;
    }
    text('testClock', '00:00:00');
    text('testHint', 'Стоп-кадр выбранного момента');
    if (!measured) text('testResult', 'Замер недоступен. Повторите тест.');
    byId('testProgress').value = BEFORE / 1000;
    text('testPosition', '…');
    seek(cue.film);
    if (!video.seeking) text('testPosition', stamp(video.currentTime * 1000));
  }
  function rehearsal(clock) {
    if (testDone || testStart === null) return 300;
    const relative = clock - testStart - BEFORE;
    if (relative >= AFTER) {
      endTest(false);
      return 500;
    }
    const position = video.currentTime * 1000;
    if (!measured && relative >= 0) {
      measured = true;
      if (relative > 70 || video.seeking || video.paused || video.readyState < 3) {
        text('testResult', 'Не удалось измерить позицию в полночь. Повторите тест.');
      } else {
        const estimate = Math.round(position - relative * video.playbackRate);
        const delta = estimate - cue.film;
        const detail = delta === 0 ? 'Позиция совпала с меткой.'
          : 'Плеер ' + (delta > 0 ? 'опережает' : 'отстаёт') + ' на ' + Math.abs(delta) + ' мс.';
        text('testResult', 'В 00:00:00 ≈ ' + stamp(estimate) + '. ' + detail);
      }
    }
    const seconds = Math.floor(relative / 1000);
    text('testClock', hms(86400 + seconds));
    text('testHint', seconds < 0 ? 'До полуночи ' + -seconds + ' с'
      : seconds === 0 ? 'Полночь' : 'После полуночи +' + seconds + ' с');
    if (clock - lastTestPaint >= 40) {
      text('testPosition', stamp(position));
      byId('testProgress').value = (relative + BEFORE) / 1000;
      lastTestPaint = clock;
    }
    tune(cue.film + relative, clock);
    // В последнюю десятую секунды привязываемся к целевой отметке чаще.
    if (relative < 0 && relative > -110) return Math.min(7, -relative);
    return Math.min(40, 1000 - ((relative + BEFORE) % 1000));
  }

  function tick() {
    clearTimeout(timeout);
    const now = Date.now(), clock = performance.now();
    render(now);
    let delay = 1000 - now % 1000;
    if (!document.hidden) {
      if (mode === 'armed') {
        const gap = start - now;
        if (gap <= 0) return show('live');
        delay = Math.min(delay, gap < 120 ? 8 : gap < 1800 ? 80 : 700);
      } else if (mode === 'test') {
        delay = Math.min(delay, rehearsal(clock));
      } else if (mode === 'live') {
        const expected = elapsedFilm(now);
        const baseRate = now - start < 60000 ? 1 + (cue.film - cue.lead) / 60000 : 1;
        tune(expected, clock, baseRate);
        delay = Math.min(delay, 115);
      }
    }
    timeout = window.setTimeout(tick, Math.max(1, delay));
  }

  function visibility() {
    if (document.hidden) {
      if (mode === 'test') endTest(true);
      else if (viewing() && !video.paused) {
        backgroundPause = true;
        video.pause();
      } else if (mode === 'arming') homeScreen('Подготовка прервана. Включите автостарт ещё раз.');
    } else if (backgroundPause && viewing()) {
      backgroundPause = false;
      if (mode === 'live') {
        const position = elapsedFilm(Date.now());
        if (position >= duration) return homeScreen('Показ завершён.');
        seek(position);
      }
      playNow();
    }
    wake();
    tick();
  }
  function stepOut() {
    const button = mode === 'test' ? test : mode === 'live' ? arm : watch;
    homeScreen();
    button.focus({ preventScroll: true });
  }
  choices.forEach(choice => choice.addEventListener('change', () => {
    if (!choice.checked || mode !== 'home') return;
    cue = cues[Number(choice.value)];
    text('status', !ready() || includesCue() ? '' : 'Для этого момента нужен более длинный файл.');
    tick();
  }));
  input.addEventListener('change', chooseFile);
  arm.addEventListener('click', schedule);
  watch.addEventListener('click', () => show('watch'));
  test.addEventListener('click', () => show('test'));
  byId('repeat').addEventListener('click', () => show('test'));
  byId('exit').addEventListener('click', stepOut);

  expand.hidden = !document.fullscreenEnabled || !player.requestFullscreen;
  expand.addEventListener('click', async () => {
    try {
      if (document.fullscreenElement) await document.exitFullscreen();
      else await player.requestFullscreen();
    } catch { expand.hidden = true; }
  });
  document.addEventListener('fullscreenchange', () => {
    const active = document.fullscreenElement === player;
    expand.title = active ? 'Свернуть' : 'Полноэкранный режим';
    expand.setAttribute('aria-label', expand.title);
  });
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && viewing() && !document.fullscreenElement) stepOut();
  });
  document.addEventListener('visibilitychange', visibility);
  window.addEventListener('pageshow', visibility);

  video.addEventListener('error', failedMedia);
  video.addEventListener('loadedmetadata', loaded);
  video.addEventListener('durationchange', loaded);
  video.addEventListener('playing', () => {
    if (mode === 'test' && !testDone && testStart === null) {
      testStart = performance.now();
      tick();
    }
    wake();
  });
  video.addEventListener('seeking', () => {
    if (mode === 'live' && !autoSeek) {
      rate(1);
      mode = player.dataset.mode = 'watch';
    }
  });
  video.addEventListener('seeked', () => {
    autoSeek = false;
    if (mode === 'test' && testDone) text('testPosition', stamp(video.currentTime * 1000));
  });
  video.addEventListener('pause', () => {
    if (mode === 'test' && !testDone && video.paused) endTest(true);
    wake();
  });
  video.addEventListener('ended', () => { if (viewing()) homeScreen('Показ завершён.'); });

  video.controls = false;
  video.controlsList?.add('nofullscreen');
  if (video.error || !video.getAttribute('src')) failedMedia();
  else if (video.readyState >= 1) loaded();
  else {
    text('status', 'Загружаем видео…');
    tick();
  }
})();
