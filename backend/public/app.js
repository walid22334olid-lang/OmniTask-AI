const STORAGE_KEY = 'enjaz_web_session_v1';

const state = {
  accessToken: null,
  refreshToken: null,
  user: null,
  platformDomain: 'enjaz.cloud',
  aiConfigured: false,
  plans: {},
  lastWebsite: null,
  lastDeliverableText: '',
  authMode: 'login',
  imageInputBase64: null,
  imageInputMime: 'image/png',
  generatedImages: [],
  selectedStore: null,
  storeCart: [],
  selectedDocFile: null
};

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined && text !== null) node.textContent = String(text);
  return node;
}

function showAlert(message, type = 'info') {
  const box = document.getElementById('global-alert');
  box.textContent = message;
  box.className = `alert ${type === 'error' ? 'error' : type === 'success' ? 'success' : ''}`;
  box.classList.remove('hidden');
}

function hideAlert() {
  document.getElementById('global-alert').classList.add('hidden');
}

function saveSession() {
  if (state.accessToken && state.refreshToken) {
    sessionStorage.setItem(
      STORAGE_KEY,
      JSON.stringify({ accessToken: state.accessToken, refreshToken: state.refreshToken })
    );
  } else {
    sessionStorage.removeItem(STORAGE_KEY);
  }
}

function loadSavedSession() {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) return;
    const parsed = JSON.parse(raw);
    state.accessToken = parsed.accessToken || null;
    state.refreshToken = parsed.refreshToken || null;
  } catch {
    sessionStorage.removeItem(STORAGE_KEY);
  }
}

async function apiFetch(path, options = {}, retryRefresh = true) {
  const headers = { ...(options.headers || {}) };
  if (options.body && !headers['Content-Type']) {
    headers['Content-Type'] = 'application/json';
  }
  if (state.accessToken) {
    headers.Authorization = `Bearer ${state.accessToken}`;
  }

  const res = await fetch(path, { ...options, headers });
  if (res.status === 401 && retryRefresh && state.refreshToken) {
    const refRes = await fetch('/api/auth/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: state.refreshToken })
    });
    if (refRes.ok) {
      const refData = await refRes.json();
      state.accessToken = refData.accessToken;
      state.refreshToken = refData.refreshToken;
      state.user = refData.user;
      saveSession();
      renderUserState();
      return apiFetch(path, options, false);
    }
    state.accessToken = null;
    state.refreshToken = null;
    state.user = null;
    saveSession();
    renderUserState();
  }

  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.message || data.error || `HTTP_${res.status}`);
    err.status = res.status;
    err.code = data.error;
    throw err;
  }
  return data;
}

function renderUserState() {
  const creditsEl = document.getElementById('sidebar-credits');
  const planEl = document.getElementById('sidebar-plan');
  const chipEl = document.getElementById('user-chip');
  const authBtn = document.getElementById('auth-action-btn');
  const adminNavBtn = document.getElementById('nav-admin-btn');

  if (state.user) {
    creditsEl.textContent = `${state.user.creditsBalance} Credits`;
    planEl.textContent = `${state.user.planId.toUpperCase()} • ${state.user.subscriptionStatus}`;
    chipEl.textContent = `${state.user.displayName} (${state.user.role})`;
    authBtn.textContent = 'تسجيل الخروج';
    adminNavBtn.classList.toggle('hidden', state.user.role !== 'ADMIN');
    document.getElementById('billing-balance').textContent = String(state.user.creditsBalance);
    document.getElementById('billing-used').textContent = String(state.user.creditsUsed);
    document.getElementById('billing-plan').textContent = state.user.planId.toUpperCase();
    document.getElementById('billing-status').textContent = state.user.subscriptionStatus;
  } else {
    creditsEl.textContent = '—';
    planEl.textContent = 'غير مسجل';
    chipEl.textContent = 'زائر';
    authBtn.textContent = 'تسجيل الدخول';
    adminNavBtn.classList.add('hidden');
  }
}

function renderPlans() {
  const grid = document.getElementById('plans-grid');
  grid.replaceChildren();
  Object.values(state.plans).forEach((plan) => {
    const card = el('div', 'item-card');
    card.appendChild(el('h3', '', plan.name));
    card.appendChild(el('div', 'stat-num', `$${plan.priceUsd}/شهرياً`));
    card.appendChild(el('div', 'credit-label', `${plan.monthlyCredits} رصيد ذكاء اصطناعي شهرياً`));
    if (plan.code !== 'free') {
      const btn = el('button', 'btn btn-primary', `اشترك في ${plan.name} عبر Stripe`);
      btn.type = 'button';
      btn.addEventListener('click', () => startCheckout(plan.code));
      card.appendChild(btn);
    } else {
      card.appendChild(el('span', 'badge', 'خطة البداية المجانية'));
    }
    grid.appendChild(card);
  });
}

async function loadInitialMeta() {
  try {
    const meta = await apiFetch('/api/plans', {}, false);
    state.plans = meta.plans || {};
    state.platformDomain = meta.platformDomain || 'enjaz.cloud';
    state.aiConfigured = Boolean(meta.aiConfigured);

    const dot = document.getElementById('ai-status-dot');
    const txt = document.getElementById('ai-status-text');
    if (state.aiConfigured) {
      dot.classList.add('ok');
      txt.textContent = 'محرك الذكاء الاصطناعي متصل وجاهز للتنفيذ';
    } else {
      dot.classList.remove('ok');
      txt.textContent = 'بانتظار ضبط GEMINI_API_KEY في متغيرات بيئة الخادم';
    }
    renderPlans();
  } catch (err) {
    showAlert(`تعذر الاتصال بالخادم: ${err.message}`, 'error');
  }
}

async function refreshProfile() {
  if (!state.accessToken) {
    renderUserState();
    return;
  }
  try {
    const data = await apiFetch('/api/auth/me');
    state.user = data.user;
    renderUserState();
  } catch {
    state.user = null;
    state.accessToken = null;
    saveSession();
    renderUserState();
  }
}

async function loadPublishedSites() {
  const container = document.getElementById('sites-list');
  container.replaceChildren();
  if (!state.user) {
    container.appendChild(el('p', 'credit-label', 'سجل الدخول لعرض مواقعك المنشورة.'));
    return;
  }
  try {
    const data = await apiFetch('/api/sites');
    if (!data.sites || data.sites.length === 0) {
      container.appendChild(el('p', 'credit-label', 'لا توجد مواقع منشورة بعد. أنشئ موقعاً من مساحة العمل ثم اضغط نشر.'));
      return;
    }
    data.sites.forEach((site) => {
      const card = el('div', 'item-card');
      card.appendChild(el('h3', '', site.name));
      card.appendChild(el('div', 'credit-label', `المعرّف: ${site.slug}`));
      card.appendChild(el('div', 'credit-label', site.publicUrl || `https://${site.slug}.${state.platformDomain}`));

      const actions = el('div', 'row-actions');
      const openLink = el('a', 'btn btn-primary', 'فتح الموقع');
      openLink.href = `/sites/${encodeURIComponent(site.slug)}`;
      openLink.target = '_blank';
      openLink.rel = 'noopener noreferrer';

      const unpubBtn = el('button', 'btn btn-danger', 'إلغاء النشر');
      unpubBtn.type = 'button';
      unpubBtn.addEventListener('click', async () => {
        try {
          await apiFetch(`/api/sites/${encodeURIComponent(site.slug)}`, { method: 'DELETE' });
          showAlert('تم إلغاء نشر الموقع.', 'success');
          loadPublishedSites();
        } catch (err) {
          showAlert(err.message, 'error');
        }
      });

      actions.appendChild(openLink);
      actions.appendChild(unpubBtn);
      card.appendChild(actions);
      container.appendChild(card);
    });
  } catch (err) {
    container.appendChild(el('p', 'credit-label', err.message));
  }
}

async function loadLedger() {
  const list = document.getElementById('ledger-list');
  list.replaceChildren();
  if (!state.user) {
    list.appendChild(el('p', 'credit-label', 'سجل الدخول لعرض سجل الرصيد.'));
    return;
  }
  try {
    const data = await apiFetch('/api/credits/ledger');
    if (!data.ledger || data.ledger.length === 0) {
      list.appendChild(el('p', 'credit-label', 'لا توجد حركات مسجلة.'));
      return;
    }
    data.ledger.forEach((entry) => {
      const row = el('div', 'ledger-row');
      row.appendChild(el('span', '', entry.reason));
      row.appendChild(el('strong', '', `${entry.delta > 0 ? '+' : ''}${entry.delta} (الرصيد: ${entry.balanceAfter})`));
      list.appendChild(row);
    });
  } catch (err) {
    list.appendChild(el('p', 'credit-label', err.message));
  }
}

async function loadAdminUsers() {
  const list = document.getElementById('admin-users-list');
  list.replaceChildren();
  if (!state.user || state.user.role !== 'ADMIN') return;
  try {
    const data = await apiFetch('/api/admin/users');
    data.users.forEach((u) => {
      const card = el('div', 'item-card');
      card.appendChild(el('strong', '', u.displayName));
      card.appendChild(el('div', 'credit-label', u.email));
      card.appendChild(el('div', 'credit-label', `الدور: ${u.role} • الرصيد: ${u.creditsBalance} • الخطة: ${u.planId}`));

      const actions = el('div', 'row-actions');
      const addCreditsBtn = el('button', 'btn btn-outline', '+100 رصيد');
      addCreditsBtn.type = 'button';
      addCreditsBtn.addEventListener('click', async () => {
        await apiFetch(`/api/admin/users/${encodeURIComponent(u.id)}/credits`, {
          method: 'POST',
          body: JSON.stringify({ delta: 100, reason: 'منحة إدارية من لوحة الويب' })
        });
        showAlert(`تمت إضافة 100 رصيد إلى ${u.email}`, 'success');
        loadAdminUsers();
      });

      const toggleRoleBtn = el('button', 'btn btn-outline', u.role === 'ADMIN' ? 'تحويل إلى USER' : 'ترقية إلى ADMIN');
      toggleRoleBtn.type = 'button';
      toggleRoleBtn.addEventListener('click', async () => {
        const nextRole = u.role === 'ADMIN' ? 'USER' : 'ADMIN';
        await apiFetch(`/api/admin/users/${encodeURIComponent(u.id)}/role`, {
          method: 'PATCH',
          body: JSON.stringify({ role: nextRole })
        });
        showAlert(`تم تحديث دور ${u.email} إلى ${nextRole}`, 'success');
        loadAdminUsers();
      });

      actions.appendChild(addCreditsBtn);
      actions.appendChild(toggleRoleBtn);
      card.appendChild(actions);
      list.appendChild(card);
    });
  } catch (err) {
    showAlert(err.message, 'error');
  }
}

async function startCheckout(planId) {
  if (!state.user) {
    openAuthModal();
    return;
  }
  try {
    hideAlert();
    const res = await apiFetch('/api/payments/create-checkout-session', {
      method: 'POST',
      body: JSON.stringify({ planId })
    });
    await refreshProfile();
    showAlert('تم إنشاء جلسة الدفع. افتح صفحة Stripe لإتمام الاشتراك، ثم تحقق من التفعيل.', 'info');
    window.open(res.checkoutUrl, '_blank', 'noopener,noreferrer');
  } catch (err) {
    showAlert(`تعذر بدء الدفع: ${err.message}`, 'error');
  }
}

function estimatePromptCost(text) {
  const p = text.toLowerCase();
  if (/متجر|store|ecommerce|سلة|منتجات/.test(p)) return 20;
  if (/موقع|landing|صفحة|website|شركة/.test(p)) return 15;
  if (/برمج|كود|أداة|code|api|تطبيق|script/.test(p)) return 10;
  if (/seo|سيو|بحث|كلمات|حلل|ملف|pdf|csv/.test(p)) return 8;
  return 5;
}

function openAuthModal() {
  document.getElementById('auth-modal').classList.remove('hidden');
}

function closeAuthModal() {
  document.getElementById('auth-modal').classList.add('hidden');
}

function setAuthMode(mode) {
  state.authMode = mode;
  document.getElementById('name-field').classList.toggle('hidden', mode !== 'register');
  document.getElementById('mode-login-btn').classList.toggle('active', mode === 'login');
  document.getElementById('mode-register-btn').classList.toggle('active', mode === 'register');
  document.getElementById('auth-submit-btn').textContent = mode === 'login' ? 'تسجيل الدخول' : 'إنشاء حساب جديد';
}

function switchTab(tabName) {
  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === tabName);
  });
  document.querySelectorAll('.tab-panel').forEach((panel) => {
    panel.classList.toggle('active', panel.id === `tab-${tabName}`);
  });
  document.getElementById('sidebar').classList.remove('open');

  if (tabName === 'sites') loadPublishedSites();
  if (tabName === 'stores') loadStores();
  if (tabName === 'domains') loadDomains();
  if (tabName === 'billing') loadLedger();
  if (tabName === 'admin') {
    loadAdminUsers();
    loadAdminPlans();
  }
}

function renderAgentResult(data) {
  const { result } = data;
  document.getElementById('pipeline-panel').classList.remove('hidden');
  document.getElementById('result-panel').classList.remove('hidden');
  document.getElementById('published-banner').classList.add('hidden');

  document.getElementById('result-category-badge').textContent = result.detectedCategory;

  const toolsRow = document.getElementById('selected-tools-row');
  toolsRow.replaceChildren();
  (result.selectedTools || []).forEach((t) => {
    toolsRow.appendChild(el('span', 'badge', t));
  });

  const stagesGrid = document.getElementById('stages-grid');
  stagesGrid.replaceChildren();
  (result.stages || []).forEach((s) => {
    const card = el('div', 'stage-card');
    card.appendChild(el('div', 'stage-title', `✓ ${s.stage}`));
    card.appendChild(el('div', 'stage-detail', s.detail));
    stagesGrid.appendChild(card);
  });

  document.getElementById('result-summary').textContent = result.summary;
  state.lastDeliverableText = result.deliverableText || '';
  document.getElementById('deliverable-box').textContent = state.lastDeliverableText;
  document.getElementById('copy-deliverable-btn').classList.toggle('hidden', !state.lastDeliverableText);

  const previewWrap = document.getElementById('preview-wrapper');
  const pubBtn = document.getElementById('publish-site-btn');
  if (result.website && result.website.htmlContent) {
    state.lastWebsite = result.website;
    document.getElementById('site-preview-frame').srcdoc = result.website.htmlContent;
    previewWrap.classList.remove('hidden');
    pubBtn.classList.remove('hidden');
  } else {
    state.lastWebsite = null;
    previewWrap.classList.add('hidden');
    pubBtn.classList.add('hidden');
  }
}

document.addEventListener('DOMContentLoaded', async () => {
  loadSavedSession();
  renderUserState();
  const stopVoiceListening = setupVoiceInput();
  setupImageStudio();
  setupStores();
  setupFileAnalyzer();
  setupDomains();
  await loadInitialMeta();
  await refreshProfile();

  document.getElementById('menu-toggle').addEventListener('click', () => {
    document.getElementById('sidebar').classList.toggle('open');
  });

  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });

  document.querySelectorAll('[data-jump-tab]').forEach((btn) => {
    btn.addEventListener('click', () => switchTab(btn.dataset.jumpTab));
  });

  document.querySelectorAll('#prompt-chips .chip').forEach((chip) => {
    chip.addEventListener('click', () => {
      const input = document.getElementById('prompt-input');
      input.value = chip.dataset.prompt || '';
      document.getElementById('cost-hint').textContent = `التكلفة التقديرية: ${estimatePromptCost(input.value)} Credits`;
    });
  });

  document.getElementById('prompt-input').addEventListener('input', (e) => {
    document.getElementById('cost-hint').textContent = `التكلفة التقديرية: ${estimatePromptCost(e.target.value)} Credits`;
  });

  document.getElementById('auth-action-btn').addEventListener('click', async () => {
    if (state.user) {
      try {
        await apiFetch('/api/auth/logout', {
          method: 'POST',
          body: JSON.stringify({ refreshToken: state.refreshToken })
        });
      } catch {
        // Clear local session regardless
      }
      state.accessToken = null;
      state.refreshToken = null;
      state.user = null;
      saveSession();
      renderUserState();
      showAlert('تم تسجيل الخروج.', 'info');
    } else {
      openAuthModal();
    }
  });

  document.getElementById('close-auth-modal').addEventListener('click', closeAuthModal);
  document.getElementById('mode-login-btn').addEventListener('click', () => setAuthMode('login'));
  document.getElementById('mode-register-btn').addEventListener('click', () => setAuthMode('register'));

  document.getElementById('auth-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    hideAlert();
    const email = document.getElementById('auth-email').value.trim();
    const password = document.getElementById('auth-password').value;
    const displayName = document.getElementById('auth-name').value.trim();

    try {
      const path = state.authMode === 'register' ? '/api/auth/register' : '/api/auth/login';
      const payload = state.authMode === 'register' ? { email, password, displayName } : { email, password };
      const data = await apiFetch(path, { method: 'POST', body: JSON.stringify(payload) }, false);
      state.accessToken = data.accessToken;
      state.refreshToken = data.refreshToken;
      state.user = data.user;
      saveSession();
      renderUserState();
      closeAuthModal();
      showAlert(`مرحباً ${data.user.displayName}!`, 'success');
    } catch (err) {
      showAlert(`فشل المصادقة: ${err.message}`, 'error');
    }
  });

  document.getElementById('agent-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    stopVoiceListening();
    hideAlert();
    if (!state.user) {
      openAuthModal();
      return;
    }
    const prompt = document.getElementById('prompt-input').value.trim();
    if (!prompt) return;

    const btn = document.getElementById('run-agent-btn');
    btn.disabled = true;
    btn.textContent = 'جاري التخطيط والتنفيذ...';
    try {
      const data = await apiFetch('/api/agent/run', {
        method: 'POST',
        body: JSON.stringify({ prompt })
      });
      state.user = data.user;
      renderUserState();
      renderAgentResult(data);
      showAlert('تم تنفيذ المهمة بنجاح!', 'success');
    } catch (err) {
      showAlert(`تعذر التنفيذ: ${err.message}`, 'error');
    } finally {
      btn.disabled = false;
      btn.textContent = 'تنفيذ المهمة بالذكاء الاصطناعي';
    }
  });

  document.getElementById('publish-site-btn').addEventListener('click', async () => {
    if (!state.lastWebsite) return;
    try {
      const res = await apiFetch('/api/sites/publish', {
        method: 'POST',
        body: JSON.stringify(state.lastWebsite)
      });
      const site = res.site;
      const banner = document.getElementById('published-banner');
      const pubLink = document.getElementById('published-public-link');
      const localBtn = document.getElementById('open-local-site-btn');
      const publicUrl = site.publicUrl || `https://${site.slug}.${state.platformDomain}`;

      pubLink.textContent = publicUrl;
      pubLink.href = `/sites/${encodeURIComponent(site.slug)}`;
      localBtn.href = `/sites/${encodeURIComponent(site.slug)}`;
      banner.classList.remove('hidden');
      showAlert(`تم نشر الموقع على ${publicUrl}`, 'success');
    } catch (err) {
      showAlert(`فشل النشر: ${err.message}`, 'error');
    }
  });

  document.getElementById('copy-pub-link-btn').addEventListener('click', async () => {
    const url = document.getElementById('published-public-link').textContent;
    if (url && navigator.clipboard) {
      await navigator.clipboard.writeText(url);
      showAlert('تم نسخ الرابط العام.', 'success');
    }
  });

  document.getElementById('copy-deliverable-btn').addEventListener('click', async () => {
    if (state.lastDeliverableText && navigator.clipboard) {
      await navigator.clipboard.writeText(state.lastDeliverableText);
      showAlert('تم نسخ النتيجة.', 'success');
    }
  });

  document.getElementById('preview-desktop-btn').addEventListener('click', () => {
    document.getElementById('site-preview-frame').classList.remove('mobile-frame');
    document.getElementById('preview-desktop-btn').classList.add('active');
    document.getElementById('preview-mobile-btn').classList.remove('active');
  });

  document.getElementById('preview-mobile-btn').addEventListener('click', () => {
    document.getElementById('site-preview-frame').classList.add('mobile-frame');
    document.getElementById('preview-mobile-btn').classList.add('active');
    document.getElementById('preview-desktop-btn').classList.remove('active');
  });

  document.getElementById('refresh-sites-btn').addEventListener('click', loadPublishedSites);
  document.getElementById('refresh-admin-btn').addEventListener('click', () => {
    loadAdminUsers();
    loadAdminPlans();
  });
  document.getElementById('verify-webhook-btn').addEventListener('click', async () => {
    if (!state.user) return openAuthModal();
    try {
      const res = await apiFetch('/api/payments/verify-status', { method: 'POST' });
      await refreshProfile();
      showAlert(res.message, res.verified ? 'success' : 'info');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });
});

function setupVoiceInput() {
  const voiceBtn = document.getElementById('voice-input-btn');
  const langSelect = document.getElementById('voice-lang-select');
  const statusEl = document.getElementById('voice-status');
  const promptInput = document.getElementById('prompt-input');
  const costHint = document.getElementById('cost-hint');

  const SpeechRecognitionApi = window.SpeechRecognition || window.webkitSpeechRecognition;

  function setStatus(text, isError = false) {
    if (!text) {
      statusEl.textContent = '';
      statusEl.classList.add('hidden');
      statusEl.classList.remove('error');
      return;
    }
    statusEl.textContent = text;
    statusEl.classList.remove('hidden');
    statusEl.classList.toggle('error', isError);
  }

  if (!SpeechRecognitionApi) {
    voiceBtn.disabled = true;
    voiceBtn.title = 'المتصفح لا يدعم Web Speech API';
    setStatus('ملاحظة: متصفحك الحالي لا يدعم الإدخال الصوتي المباشر (جرّب Chrome أو Edge).', true);
    return () => {};
  }

  let recognition = null;
  let isListening = false;
  let basePromptText = '';

  function updateListeningUi(active) {
    isListening = active;
    voiceBtn.classList.toggle('listening', active);
    voiceBtn.setAttribute('aria-pressed', active ? 'true' : 'false');
    voiceBtn.textContent = active ? '⏹️ إيقاف الاستماع' : '🎙️ إدخال صوتي';
  }

  function stopListening() {
    if (recognition && isListening) {
      try {
        recognition.stop();
      } catch {
        // Ignore stop errors if session already ended
      }
    }
    updateListeningUi(false);
  }

  voiceBtn.addEventListener('click', () => {
    if (isListening) {
      stopListening();
      setStatus('تم إيقاف الإدخال الصوتي.');
      return;
    }

    basePromptText = promptInput.value.trim();
    recognition = new SpeechRecognitionApi();
    recognition.lang = langSelect.value || 'ar-SA';
    recognition.continuous = true;
    recognition.interimResults = true;

    recognition.onstart = () => {
      updateListeningUi(true);
      setStatus('🎙️ جاري الاستماع... تحدث الآن لكتابة طلبك في المربع.');
    };

    recognition.onresult = (event) => {
      let finalChunk = '';
      let interimChunk = '';
      for (let i = 0; i < event.results.length; i += 1) {
        const transcript = event.results[i][0]?.transcript || '';
        if (event.results[i].isFinal) {
          finalChunk += `${transcript} `;
        } else {
          interimChunk += transcript;
        }
      }
      const spoken = `${finalChunk}${interimChunk}`.trim();
      const combined = basePromptText && spoken ? `${basePromptText} ${spoken}` : (basePromptText || spoken);
      promptInput.value = combined;
      costHint.textContent = `التكلفة التقديرية: ${estimatePromptCost(combined)} Credits`;
    };

    recognition.onerror = (event) => {
      const messages = {
        'not-allowed': 'تم رفض إذن الميكروفون. يرجى السماح بالوصول إلى الميكروفون من إعدادات المتصفح.',
        'service-not-allowed': 'خدمة التعرف على الكلام غير مسموحة في هذا السياق.',
        'no-speech': 'لم يتم التقاط أي صوت، حاول التحدث بوضوح قرب الميكروفون.',
        'audio-capture': 'لم يتم العثور على ميكروفون متصل بجهازك.',
        network: 'تعذر الاتصال بخدمة التعرف على الكلام عبر الشبكة.'
      };
      setStatus(messages[event.error] || `حدث خطأ في الإدخال الصوتي: ${event.error}`, true);
      updateListeningUi(false);
    };

    recognition.onend = () => {
      updateListeningUi(false);
    };

    try {
      recognition.start();
    } catch (err) {
      setStatus(`تعذر بدء التسجيل الصوتي: ${err.message}`, true);
      updateListeningUi(false);
    }
  });

  langSelect.addEventListener('change', () => {
    if (isListening) {
      stopListening();
      setStatus('تم تغيير اللغة — اضغط على زر الإدخال الصوتي للمتابعة.');
    }
  });

  return stopListening;
}

function setupImageStudio() {
  const form = document.getElementById('image-studio-form');
  const opSelect = document.getElementById('image-op-select');
  const aspectSelect = document.getElementById('image-aspect-select');
  const uploadRow = document.getElementById('image-upload-row');
  const fileInput = document.getElementById('image-file-input');
  const fileNameEl = document.getElementById('image-file-name');
  const clearBtn = document.getElementById('clear-input-image-btn');
  const previewImg = document.getElementById('input-image-preview');
  const promptInput = document.getElementById('image-prompt-input');
  const submitBtn = document.getElementById('run-image-btn');
  const gallery = document.getElementById('images-gallery');

  function syncOpUi() {
    const isGenerate = opSelect.value === 'GENERATE';
    uploadRow.classList.toggle('hidden', isGenerate);
    submitBtn.textContent = isGenerate ? 'إنشاء الصورة الآن' : 'تعديل الصورة الآن';
    if (isGenerate) {
      previewImg.classList.add('hidden');
    } else if (state.imageInputBase64) {
      previewImg.classList.remove('hidden');
    }
  }

  function setInputImage(base64Data, mimeType, label) {
    const safeMime = ['image/png', 'image/jpeg', 'image/webp'].includes(mimeType) ? mimeType : 'image/png';
    state.imageInputBase64 = base64Data;
    state.imageInputMime = safeMime;
    previewImg.src = `data:${safeMime};base64,${base64Data}`;
    previewImg.classList.remove('hidden');
    clearBtn.classList.remove('hidden');
    fileNameEl.textContent = label || 'صورة جاهزة للتعديل';
  }

  function clearInputImage() {
    state.imageInputBase64 = null;
    state.imageInputMime = 'image/png';
    fileInput.value = '';
    previewImg.removeAttribute('src');
    previewImg.classList.add('hidden');
    clearBtn.classList.add('hidden');
    fileNameEl.textContent = 'لم يتم اختيار صورة بعد';
  }

  function renderGallery() {
    gallery.replaceChildren();
    if (state.generatedImages.length === 0) {
      gallery.appendChild(el('p', 'credit-label', 'ستظهر هنا الصور التي تنشئها أو تعدّلها عبر gemini-nano-banana-2.1.'));
      return;
    }
    state.generatedImages.forEach((item) => {
      const card = el('div', 'item-card');
      const imgEl = document.createElement('img');
      imgEl.className = 'gallery-img';
      imgEl.src = `data:${item.mimeType};base64,${item.imageBase64}`;
      imgEl.alt = item.prompt || 'صورة مولّدة';
      card.appendChild(imgEl);
      card.appendChild(el('span', 'badge', `${item.operationType} • ${item.aspectRatio}`));
      card.appendChild(el('div', 'credit-label', item.prompt || 'تعديل صورة'));

      const actions = el('div', 'row-actions');
      const editBtn = el('button', 'btn btn-outline', 'تعديل هذه الصورة');
      editBtn.type = 'button';
      editBtn.addEventListener('click', () => {
        opSelect.value = 'EDIT';
        syncOpUi();
        setInputImage(item.imageBase64, item.mimeType, 'صورة محددة من المعرض');
        promptInput.focus();
      });

      const dlLink = el('a', 'btn btn-primary', 'تحميل');
      dlLink.href = `data:${item.mimeType};base64,${item.imageBase64}`;
      dlLink.download = `enjaz-${Date.now()}.png`;

      actions.appendChild(editBtn);
      actions.appendChild(dlLink);
      card.appendChild(actions);
      gallery.appendChild(card);
    });
  }

  opSelect.addEventListener('change', syncOpUi);
  clearBtn.addEventListener('click', clearInputImage);

  fileInput.addEventListener('change', () => {
    const file = fileInput.files?.[0];
    if (!file) return;
    if (file.size > 10 * 1024 * 1024) {
      showAlert('حجم الصورة يتجاوز الحد الأقصى المسموح (10MB).', 'error');
      return;
    }
    const reader = new FileReader();
    reader.onload = () => {
      const result = String(reader.result || '');
      const commaIdx = result.indexOf(',');
      if (commaIdx === -1) return;
      const base64Part = result.slice(commaIdx + 1);
      setInputImage(base64Part, file.type || 'image/png', file.name);
    };
    reader.readAsDataURL(file);
  });

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    hideAlert();
    if (!state.user) {
      openAuthModal();
      return;
    }

    const operationType = opSelect.value;
    const prompt = promptInput.value.trim();
    if ((operationType === 'GENERATE' || operationType === 'EDIT') && prompt.length < 2) {
      showAlert('يرجى كتابة وصف واضح للصورة أو التعديل المطلوب.', 'error');
      return;
    }
    if (operationType !== 'GENERATE' && !state.imageInputBase64) {
      showAlert('يرجى اختيار صورة أولاً لتطبيق التعديل عليها.', 'error');
      return;
    }

    submitBtn.disabled = true;
    submitBtn.textContent = 'جاري إنشاء/تعديل الصورة عبر Nano Banana 2.1...';
    try {
      const data = await apiFetch('/api/images/generate', {
        method: 'POST',
        body: JSON.stringify({
          prompt,
          operationType,
          aspectRatio: aspectSelect.value,
          inputImageBase64: operationType === 'GENERATE' ? null : state.imageInputBase64,
          inputMimeType: state.imageInputMime
        })
      });
      state.user = data.user;
      renderUserState();
      state.generatedImages.unshift({
        ...data.image,
        prompt: prompt || operationType
      });
      renderGallery();
      showAlert('تمت معالجة الصورة بنجاح!', 'success');
    } catch (err) {
      showAlert(`فشل توليد/تعديل الصورة: ${err.message}`, 'error');
    } finally {
      submitBtn.disabled = false;
      syncOpUi();
    }
  });

  syncOpUi();
  renderGallery();
}

async function loadStores() {
  const list = document.getElementById('stores-list');
  const detailPanel = document.getElementById('store-detail-panel');
  list.replaceChildren();
  if (!state.user) {
    detailPanel.classList.add('hidden');
    list.appendChild(el('p', 'credit-label', 'سجل الدخول لإنشاء وإدارة متاجرك الإلكترونية.'));
    return;
  }
  try {
    const data = await apiFetch('/api/stores');
    const stores = data.stores || [];
    if (stores.length === 0) {
      detailPanel.classList.add('hidden');
      list.appendChild(el('p', 'credit-label', 'لا توجد متاجر بعد. أنشئ متجرك الأول أعلاه.'));
      return;
    }
    stores.forEach((store) => {
      const card = el('div', 'item-card');
      card.appendChild(el('h3', '', store.name));
      card.appendChild(el('span', 'badge', `${store.currency} • ${store.slug}`));
      const openBtn = el('button', 'btn btn-primary', 'إدارة المنتجات والطلبات');
      openBtn.type = 'button';
      openBtn.addEventListener('click', () => selectStore(store));
      card.appendChild(openBtn);
      list.appendChild(card);
    });
    if (state.selectedStore) {
      const refreshed = stores.find((s) => s.id === state.selectedStore.id);
      if (refreshed) {
        await selectStore(refreshed);
      } else {
        state.selectedStore = null;
        detailPanel.classList.add('hidden');
      }
    }
  } catch (err) {
    showAlert(err.message, 'error');
  }
}

function renderStoreCart() {
  const cartBox = document.getElementById('store-cart-items');
  cartBox.replaceChildren();
  if (!state.storeCart.length) {
    cartBox.textContent = 'السلة فارغة';
    return;
  }
  let total = 0;
  state.storeCart.forEach((entry, idx) => {
    total += entry.price * entry.qty;
    const row = el('div', 'ledger-row');
    row.appendChild(el('span', '', `${entry.name} × ${entry.qty}`));
    const right = el('div', 'row-actions');
    right.appendChild(el('strong', '', `${(entry.price * entry.qty).toFixed(2)} ${state.selectedStore?.currency || 'SAR'}`));
    const rmBtn = el('button', 'btn btn-small', 'حذف');
    rmBtn.type = 'button';
    rmBtn.addEventListener('click', () => {
      state.storeCart.splice(idx, 1);
      renderStoreCart();
    });
    right.appendChild(rmBtn);
    row.appendChild(right);
    cartBox.appendChild(row);
  });
  const totalEl = el('div', 'credit-label', `الإجمالي: ${total.toFixed(2)} ${state.selectedStore?.currency || 'SAR'}`);
  totalEl.style.marginTop = '8px';
  totalEl.style.fontWeight = '700';
  cartBox.appendChild(totalEl);
}

async function selectStore(store) {
  state.selectedStore = store;
  state.storeCart = [];
  renderStoreCart();
  document.getElementById('store-detail-panel').classList.remove('hidden');
  document.getElementById('selected-store-title').textContent = `إدارة: ${store.name}`;
  document.getElementById('selected-store-slug').textContent = `${store.currency} • ${store.slug}`;
  await Promise.all([loadStoreProducts(store.id), loadStoreOrders(store.id)]);
}

async function loadStoreProducts(storeId) {
  const container = document.getElementById('store-products-list');
  container.replaceChildren();
  const data = await apiFetch(`/api/stores/${encodeURIComponent(storeId)}/products`);
  const products = data.products || [];
  if (!products.length) {
    container.appendChild(el('p', 'credit-label', 'لا توجد منتجات بعد. أضف أول منتج أعلاه.'));
    return;
  }
  products.forEach((p) => {
    const card = el('div', 'item-card');
    card.appendChild(el('strong', '', p.name));
    card.appendChild(el('span', 'badge', p.category || 'عام'));
    card.appendChild(el('div', 'credit-label', `${Number(p.price).toFixed(2)} ${state.selectedStore?.currency || 'SAR'}`));
    const addBtn = el('button', 'btn btn-outline', 'أضف إلى السلة');
    addBtn.type = 'button';
    addBtn.addEventListener('click', () => {
      const existing = state.storeCart.find((c) => c.id === p.id);
      if (existing) {
        existing.qty += 1;
      } else {
        state.storeCart.push({ id: p.id, name: p.name, price: Number(p.price), qty: 1 });
      }
      renderStoreCart();
    });
    card.appendChild(addBtn);
    container.appendChild(card);
  });
}

async function loadStoreOrders(storeId) {
  const list = document.getElementById('store-orders-list');
  list.replaceChildren();
  const data = await apiFetch(`/api/stores/${encodeURIComponent(storeId)}/orders`);
  const orders = data.orders || [];
  if (!orders.length) {
    list.appendChild(el('p', 'credit-label', 'لا توجد طلبات مسجلة لهذا المتجر بعد.'));
    return;
  }
  orders.forEach((o) => {
    const row = el('div', 'ledger-row');
    row.appendChild(el('span', '', `${o.customerName} (${o.paymentStatus}) — ${o.itemsSummary || 'طلب'}`));
    row.appendChild(el('strong', '', `${Number(o.totalAmount).toFixed(2)} ${state.selectedStore?.currency || 'SAR'}`));
    list.appendChild(row);
  });
}

function setupStores() {
  document.getElementById('refresh-stores-btn').addEventListener('click', loadStores);

  document.getElementById('create-store-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    if (!state.user) return openAuthModal();
    const nameInput = document.getElementById('store-name-input');
    const currency = document.getElementById('store-currency-select').value;
    try {
      const data = await apiFetch('/api/stores', {
        method: 'POST',
        body: JSON.stringify({ name: nameInput.value.trim(), currency })
      });
      nameInput.value = '';
      state.selectedStore = data.store;
      await loadStores();
      showAlert(`تم إنشاء متجر "${data.store.name}" بنجاح.`, 'success');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });

  document.getElementById('add-product-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    if (!state.user || !state.selectedStore) return;
    const nameEl = document.getElementById('prod-name-input');
    const catEl = document.getElementById('prod-cat-input');
    const priceEl = document.getElementById('prod-price-input');
    try {
      await apiFetch(`/api/stores/${encodeURIComponent(state.selectedStore.id)}/products`, {
        method: 'POST',
        body: JSON.stringify({
          name: nameEl.value.trim(),
          category: catEl.value.trim() || 'عام',
          price: Number(priceEl.value)
        })
      });
      nameEl.value = '';
      catEl.value = '';
      priceEl.value = '';
      await loadStoreProducts(state.selectedStore.id);
      showAlert('تمت إضافة المنتج بنجاح.', 'success');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });

  document.getElementById('checkout-order-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    if (!state.user || !state.selectedStore) return;
    if (!state.storeCart.length) {
      showAlert('أضف منتجاً واحداً على الأقل إلى السلة أولاً.', 'error');
      return;
    }
    const custName = document.getElementById('order-cust-name');
    const custEmail = document.getElementById('order-cust-email');
    const payMethod = document.getElementById('order-pay-method').value;
    const totalAmount = state.storeCart.reduce((acc, item) => acc + item.price * item.qty, 0);
    const itemsSummary = state.storeCart.map((i) => `${i.name}×${i.qty}`).join('، ');
    try {
      await apiFetch(`/api/stores/${encodeURIComponent(state.selectedStore.id)}/orders`, {
        method: 'POST',
        body: JSON.stringify({
          customerName: custName.value.trim(),
          customerEmail: custEmail.value.trim(),
          totalAmount,
          itemsSummary,
          paymentMethod: payMethod
        })
      });
      custName.value = '';
      custEmail.value = '';
      state.storeCart = [];
      renderStoreCart();
      await loadStoreOrders(state.selectedStore.id);
      showAlert('تم تسجيل الطلب بنجاح.', 'success');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });
}

function setupFileAnalyzer() {
  const fileInput = document.getElementById('doc-file-input');
  const fileNameEl = document.getElementById('doc-file-name');
  const form = document.getElementById('file-analyze-form');
  const runBtn = document.getElementById('run-file-btn');
  const outputEl = document.getElementById('file-analysis-output');

  fileInput.addEventListener('change', () => {
    const file = fileInput.files?.[0];
    if (!file) {
      state.selectedDocFile = null;
      fileNameEl.textContent = 'لم يتم اختيار ملف بعد';
      return;
    }
    if (file.size > 10 * 1024 * 1024) {
      showAlert('حجم الملف يتجاوز الحد المسموح (10MB).', 'error');
      fileInput.value = '';
      return;
    }
    state.selectedDocFile = file;
    fileNameEl.textContent = `${file.name} (${Math.max(1, Math.round(file.size / 1024))} KB)`;
  });

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    hideAlert();
    if (!state.user) return openAuthModal();
    const file = state.selectedDocFile;
    if (!file) {
      showAlert('يرجى اختيار ملف للتحليل أولاً.', 'error');
      return;
    }

    runBtn.disabled = true;
    runBtn.textContent = 'جاري تحليل الملف بالذكاء الاصطناعي...';
    try {
      const mimeType = file.type || (file.name.endsWith('.pdf') ? 'application/pdf' : 'text/plain');
      const isBinary = mimeType === 'application/pdf' || mimeType.startsWith('image/');
      let textContent = '';
      let fileBase64 = null;

      if (isBinary) {
        fileBase64 = await new Promise((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => {
            const raw = String(reader.result || '');
            const idx = raw.indexOf(',');
            resolve(idx === -1 ? '' : raw.slice(idx + 1));
          };
          reader.onerror = () => reject(new Error('تعذر قراءة الملف'));
          reader.readAsDataURL(file);
        });
      } else {
        textContent = await file.text();
      }

      const question = document.getElementById('doc-question-input').value.trim();
      const data = await apiFetch('/api/files/analyze', {
        method: 'POST',
        body: JSON.stringify({
          fileName: file.name,
          mimeType,
          textContent,
          fileBase64,
          question
        })
      });
      state.user = data.user;
      renderUserState();
      outputEl.textContent = data.analysis.analysisText;
      outputEl.classList.remove('hidden');
      showAlert('تم تحليل الملف بنجاح!', 'success');
    } catch (err) {
      showAlert(`فشل تحليل الملف: ${err.message}`, 'error');
    } finally {
      runBtn.disabled = false;
      runBtn.textContent = 'تحليل الملف الآن';
    }
  });
}

async function loadDomains() {
  const list = document.getElementById('domains-list');
  list.replaceChildren();
  if (!state.user) {
    list.appendChild(el('p', 'credit-label', 'سجل الدخول لعرض وربط الدومينات المخصصة.'));
    return;
  }
  try {
    const data = await apiFetch('/api/domains');
    const domains = data.domains || [];
    if (!domains.length) {
      list.appendChild(el('p', 'credit-label', 'لا توجد دومينات مربوطة بعد.'));
      return;
    }
    domains.forEach((d) => {
      const card = el('div', 'item-card');
      card.appendChild(el('h3', '', d.domainName));
      card.appendChild(el('span', 'badge', `SSL: ${d.sslStatus}`));
      card.appendChild(el('div', 'credit-label', `CNAME Target: ${d.dnsTarget}`));
      card.appendChild(el('div', 'credit-label', `TXT Record: ${d.verificationTxt}`));
      if (d.linkedSiteSlug) {
        card.appendChild(el('div', 'credit-label', `مربوط بالموقع: ${d.linkedSiteSlug}`));
      }
      list.appendChild(card);
    });
  } catch (err) {
    showAlert(err.message, 'error');
  }
}

function setupDomains() {
  document.getElementById('refresh-domains-btn').addEventListener('click', loadDomains);

  document.getElementById('check-domain-btn').addEventListener('click', async () => {
    if (!state.user) return openAuthModal();
    const domainName = document.getElementById('domain-name-input').value.trim();
    const resultEl = document.getElementById('domain-check-result');
    if (!domainName) return;
    try {
      const res = await apiFetch('/api/domains/check', {
        method: 'POST',
        body: JSON.stringify({ domainName })
      });
      resultEl.textContent = res.available
        ? `الدومين ${res.domainName} متاح للربط الآن.`
        : `الدومين ${res.domainName} مسجل بالفعل.`;
      resultEl.classList.remove('hidden');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });

  document.getElementById('domain-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    if (!state.user) return openAuthModal();
    const domainInput = document.getElementById('domain-name-input');
    const slugInput = document.getElementById('domain-site-slug');
    try {
      const data = await apiFetch('/api/domains/connect', {
        method: 'POST',
        body: JSON.stringify({
          domainName: domainInput.value.trim(),
          linkedSiteSlug: slugInput.value.trim() || null
        })
      });
      domainInput.value = '';
      slugInput.value = '';
      await loadDomains();
      showAlert(`تم تجهيز سجلات DNS وSSL للدومين ${data.domain.domainName}`, 'success');
    } catch (err) {
      showAlert(err.message, 'error');
    }
  });
}

async function loadAdminPlans() {
  const list = document.getElementById('admin-plans-list');
  list.replaceChildren();
  if (!state.user || state.user.role !== 'ADMIN') return;
  Object.values(state.plans).forEach((plan) => {
    const card = el('div', 'item-card');
    card.appendChild(el('strong', '', `${plan.name} (${plan.code})`));

    const priceInput = document.createElement('input');
    priceInput.type = 'number';
    priceInput.min = '0';
    priceInput.step = '0.01';
    priceInput.value = String(plan.priceUsd);
    priceInput.setAttribute('aria-label', `سعر خطة ${plan.name}`);

    const creditsInput = document.createElement('input');
    creditsInput.type = 'number';
    creditsInput.min = '0';
    creditsInput.step = '1';
    creditsInput.value = String(plan.monthlyCredits);
    creditsInput.setAttribute('aria-label', `رصيد خطة ${plan.name}`);

    const saveBtn = el('button', 'btn btn-primary', 'حفظ التعديلات');
    saveBtn.type = 'button';
    saveBtn.addEventListener('click', async () => {
      try {
        await apiFetch(`/api/admin/plans/${encodeURIComponent(plan.code)}`, {
          method: 'PATCH',
          body: JSON.stringify({
            priceUsd: Number(priceInput.value),
            monthlyCredits: Number.parseInt(creditsInput.value, 10)
          })
        });
        await loadInitialMeta();
        loadAdminPlans();
        showAlert(`تم تحديث خطة ${plan.name} بنجاح.`, 'success');
      } catch (err) {
        showAlert(err.message, 'error');
      }
    });

    card.appendChild(el('span', 'credit-label', 'السعر الشهري ($ USD):'));
    card.appendChild(priceInput);
    card.appendChild(el('span', 'credit-label', 'الرصيد الشهري (Credits):'));
    card.appendChild(creditsInput);
    card.appendChild(saveBtn);
    list.appendChild(card);
  });
}


