'use strict';
const $ = sel => document.querySelector(sel);
const $$ = sel => Array.from(document.querySelectorAll(sel));
const root = document.documentElement;
const save = (key, value) => { try { localStorage.setItem(key, value); } catch {} };
const read = key => { try { return localStorage.getItem(key); } catch { return null; } };
const menu = $('#menu'), nav = $('#sections'), theme = $('#theme'), lang = $('#lang');
const addr = $('#url'), sample = $('#sample'), copy = $('#copy'), auth = $('#auth');
const option = new URLSearchParams(location.search).get('lang');
let korean = (option || read('phone-lang') || navigator.language).toLowerCase().startsWith('ko');
const tr = (en, ko) => korean ? ko : en;
const phrases = $$('[data-ko]').map(node => [node, node.textContent, node.dataset.ko]);
const picture = $('.drawing img'), shot = $('.screen img');
const artAlt = picture.alt, screenshotAlt = shot.alt, title = document.title;
const meta = $('meta[name="description"]'), description = meta.content, base = $('.github').href;
function syncTheme() {
  const dark = root.dataset.theme === 'dark';
  theme.setAttribute('aria-pressed', String(dark));
  theme.setAttribute('aria-label', tr('Dark mode', '다크 모드'));
  theme.title = dark ? tr('Light mode','라이트 모드') : tr('Dark mode','다크 모드');
  $('meta[name="theme-color"]').content = dark ? '#0a0e17' : '#ffffff';
}
theme.addEventListener('click', () => {
  root.dataset.theme = root.dataset.theme === 'dark' ? 'light' : 'dark';
  save('phone-theme',root.dataset.theme);
  syncTheme();
});
function showMenu(open) {
  nav.classList.toggle('visible',open);
  menu.setAttribute('aria-expanded',String(open));
}
menu.addEventListener('click', () => showMenu(!nav.classList.contains('visible')));
document.addEventListener('click', e => { if (!menu.contains(e.target)) showMenu(false); });
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && nav.classList.contains('visible')) {showMenu(false); menu.focus();}
});
document.addEventListener('focusin', e => { if (!e.target.closest('header')) showMenu(false); });
matchMedia('(min-width:921px)').addEventListener('change', () => showMenu(false));
const dialog = $('#detail');
$('#zoom').addEventListener('click', () => dialog.showModal());
dialog.addEventListener('click', e => { if (e.target === dialog) dialog.close(); });
const routes = {ollama:'/api/chat',openai:'/v1/chat/completions',systemone:'/v1/systemone'};
let route = 'ollama', resetCopy;
const tabs = $$('.tab-list button');
function clearStatus() {
  clearTimeout(resetCopy);
  copy.classList.remove('done');
  $('#copy span').textContent = tr('Copy','복사');
}
function validHost(value) {
  if (!/^http:\/\/[a-z0-9.\-\[\]:]+\/?$/i.test(value)) return '';
  try {
    const url = new URL(value);
    if (!url.hostname || url.hostname.startsWith('-') || url.port==='0') return '';
    return url.origin;
  } catch { return ''; }
}
function highlight(source) {
  const tokens = source.split(/(http:\/\/[^\s"]+|"[^"\n]*"|\bfalse\b)/g);
  sample.replaceChildren(...tokens.map((item,idx)=>{
    if (idx%2===0 || (tokens[idx+1]||'').startsWith(':')) return document.createTextNode(item);
    const token = document.createElement('span');
    token.textContent = item;
    token.className = item.startsWith('http') ? 'url' : (item==='false' ? 'bool' : 'val');
    return token;
  }));
}
function updateExample() {
  clearStatus();
  for (const tab of tabs) tab.setAttribute('aria-pressed',String(tab.dataset.api===route));
  const server = validHost(addr.value.trim());
  $('#err').hidden = Boolean(server);
  addr.setAttribute('aria-invalid',String(!server));
  copy.disabled = !server;
  $('#model').textContent = 'POST ' + routes[route];
  $('#tip').textContent = auth.checked
    ? tr('Set PHONE_API_KEY in your terminal to the key from Settings. Keep the key off this page.', '터미널에서 PHONE_API_KEY 환경 변수에 앱 설정의 키를 지정하세요. 이 페이지에 키를 입력할 필요가 없습니다.')
    : tr('Use a trusted network. For shared networks, enable the API key in Settings first.', '신뢰하는 네트워크를 사용하세요. 공유 네트워크에서는 설정에서 API 키 인증을 먼저 켜세요.');
  if (!server) { sample.textContent = ''; return; }
  const lines = ['curl -sS '+server+routes[route], '  -H "Content-Type: application/json"'];
  if (auth.checked) lines.push('  -H "Authorization: Bearer $PHONE_API_KEY"');
  const body = ['{','  "model": "pocketllm-diagnostic:latest",'];
  if (route === 'systemone') {
    body.push('  "state": {"battery_pct": 90},','  "questions": {','    "ready": {','      "type": "choice",','      "instructions": "Choose a power mode.",','      "criteria": ["normal", "save"]','    }','  }');
  } else {
    body.push('  "messages": [','    {"role": "user", "content": "Hello!"}','  ],','  "stream": false');
  }
  body.push('}');
  lines.push("  -d '"+body.join('\n')+"'");
  highlight(lines.join(' '+String.fromCharCode(92)+'\n'));
}
tabs.forEach(tab => tab.addEventListener('click', () => {
  route = tab.dataset.api;
  updateExample();
}));
addr.addEventListener('input',updateExample);
auth.addEventListener('change',updateExample);
copy.addEventListener('click', async () => {
  if (!validHost(addr.value.trim())) return;
  let copied = false;
  try { await navigator.clipboard.writeText(sample.textContent); copied = true; } catch {
    const select = window.getSelection();
    const range = document.createRange();
    range.selectNodeContents(sample);
    select.removeAllRanges();
    select.addRange(range);
    try {copied = document.execCommand('copy');} catch {}
    if (copied) select.removeAllRanges();
  }
  clearStatus();
  copy.classList.toggle('done',copied);
  $('#copy span').textContent = copied ? tr('Copied','복사 완료') : tr('Select and copy','선택 후 복사');
  resetCopy = setTimeout(clearStatus,2100);
});
function translate() {
  root.lang = tr('en','ko');
  document.title = tr(title,'PhoneLLMAPI — 내 손안의 LLM 서버');
  meta.content = tr(description,$('.sub').dataset.ko);
  phrases.forEach(([node,en,ko]) => {node.textContent=tr(en,ko);});
  lang.lang = tr('ko','en');
  $('#lang span').textContent = tr('한국어','EN');
  lang.setAttribute('aria-label',tr('한국어로 보기','Switch to English'));
  menu.setAttribute('aria-label',tr('Menu','메뉴'));
  nav.setAttribute('aria-label',tr('Navigation','페이지 탐색'));
  picture.alt=tr(artAlt,'스마트폰의 llama.cpp와 Vulkan으로 LLM을 실행하는 구조도');
  shot.alt=$('.wide-shot img').alt=tr(screenshotAlt,'사용 중인 모델과 실시간 성능, 요청 로그를 보여주는 가로 모드 대시보드');
  dialog.setAttribute('aria-label',tr('PhoneLLMAPI dashboard','PhoneLLMAPI 대시보드'));
  $('#zoom').setAttribute('aria-label',tr('Expand dashboard screenshot','대시보드 화면 확대'));
  $('#detail button').setAttribute('aria-label',tr('Close','닫기'));
  $('.docs').href = base + tr('#api-reference','/blob/main/README.ko.md#api-요약');
  syncTheme();
  updateExample();
}
lang.addEventListener('click', () => {
  korean = !korean;
  save('phone-lang',tr('en','ko'));
  if (option) {
    const link = new URL(location.href);
    link.searchParams.set('lang',root.lang==='ko'?'en':'ko');
    history.replaceState(null,'',link);
  }
  translate();
});
translate();
if ('IntersectionObserver' in window) {
  const observe = new IntersectionObserver(entries => {
    for (const item of entries) {
      if(item.isIntersecting && item.target.id==='performance') item.target.classList.add('bars-on');
      const a = nav.querySelector('[href="#'+item.target.id+'"]');
      if (item.isIntersecting) a.setAttribute('aria-current','location');
      else a.removeAttribute('aria-current');
    }
  },{rootMargin:'-18% 0px -55% 0px'});
  $$('nav a[href^="#"]').forEach(a=>observe.observe($(a.hash)));
}
