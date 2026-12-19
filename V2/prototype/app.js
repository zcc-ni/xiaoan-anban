'use strict';
/* 小安 V2 · 交互式设计原型（仅设计演示，不连接真实后端 / GPT） */
(() => {
  const app = document.getElementById('app');
  const phoneScreen = document.getElementById('phone-screen');
  const notesEl = document.getElementById('screen-notes');
  const navBtns = Array.from(document.querySelectorAll('#screen-nav [data-nav]'));

  const SEED_REMINDER = {
    id: 'r-seed-1',
    category: 'REPAIR',
    summary: '家里可能需要修灯，方便时联系确认。',
    priority: 'NORMAL',
    status: 'OPEN',
    time: '今天 09:40',
    urgent: false,
    demo: true
  };

  const SEED_TRANSCRIPTS = [
    {
      id: 't-seed-1',
      time: '09:40',
      range: '00:12 – 00:18',
      lines: [
        { t: '00:00', text: '客厅灯坏了好几天，' },
        { t: '00:02', text: '旧鞋磨脚的事别告诉小杰。' }
      ],
      outcome: 'reminder',
      outcomeLabel: '已生成提醒摘要 · 仅摘要可上报'
    },
    {
      id: 't-seed-2',
      time: '09:38',
      range: '00:00 – 00:02',
      lines: [{ t: '00:00', text: '今天吃了面。' }],
      outcome: 'ignore',
      outcomeLabel: '未生成提醒'
    }
  ];

  const SAMPLES = {
    lamp: {
      text: '客厅灯坏了好几天，旧鞋磨脚的事别告诉小杰。',
      lines: [
        { t: '00:00', text: '客厅灯坏了好几天，' },
        { t: '00:02', text: '旧鞋磨脚的事别告诉小杰。' }
      ],
      range: '00:00 – 00:05',
      outcome: 'reminder',
      outcomeLabel: '已生成提醒摘要 · 仅摘要可上报',
      reminder: {
        category: 'REPAIR',
        summary: '家里可能需要修灯，方便时联系确认。',
        priority: 'NORMAL',
        urgent: false
      },
      toast: '已上报摘要，子女端会收到提醒',
      toastKind: ''
    },
    fixed: {
      text: '灯已经修好了。',
      lines: [{ t: '00:00', text: '灯已经修好了。' }],
      range: '00:00 – 00:02',
      outcome: 'resolved',
      outcomeLabel: '已上报 RESOLVED · 关闭活动提醒',
      toast: '已标记修好，子女端提醒已关闭',
      toastKind: ''
    },
    deny: {
      text: '灯坏了，这件事别告诉小杰。',
      lines: [{ t: '00:00', text: '灯坏了，这件事别告诉小杰。' }],
      range: '00:00 – 00:03',
      outcome: 'deny',
      outcomeLabel: '已上报 DENY · 撤销活动提醒',
      toast: '已按老人意愿撤销提醒',
      toastKind: ''
    },
    fall: {
      text: '我摔倒了，起不来。',
      lines: [{ t: '00:00', text: '我摔倒了，起不来。' }],
      range: '00:00 – 00:03',
      outcome: 'urgent',
      outcomeLabel: '已生成安全求助 · URGENT 优先',
      reminder: {
        category: 'URGENT',
        summary: '老人端检测到可能的安全求助，请立即联系确认。',
        priority: 'URGENT',
        urgent: true
      },
      toast: '已发送安全求助（URGENT），子女端高优先级提醒',
      toastKind: 'danger'
    },
    neighbor: {
      text: '邻居家的灯坏了。',
      lines: [{ t: '00:00', text: '邻居家的灯坏了。' }],
      range: '00:00 – 00:02',
      outcome: 'ignore',
      outcomeLabel: '已识别为不相关 · IGNORE',
      toast: '已记录，不产生提醒（IGNORE）',
      toastKind: ''
    },
    chat: {
      text: '今天吃了面。',
      lines: [{ t: '00:00', text: '今天吃了面。' }],
      range: '00:00 – 00:02',
      outcome: 'ignore',
      outcomeLabel: '未生成提醒（IGNORE）',
      toast: '已记录，不产生提醒（IGNORE）',
      toastKind: ''
    }
  };

  const NOTES = {
    role: {
      title: '角色入口',
      desc: '一台手机、两种角色：老人进入守护，子女进入提醒。完整对话留在老人手机，子女端只看摘要。',
      items: [
        '同一 APK 内切换角色；演示开始前先在“连接设置”核对局域网地址。',
        '真实手机演示：服务端地址填电脑的局域网 IP，不再使用模拟器地址 10.0.2.2。',
        '子女端永远没有完整转写或原始音频。'
      ],
      kicker: '点击任一角色卡片进入对应端；老人端需手动点“开始守护”。'
    },
    elder: {
      title: '老人端 · 守护',
      desc: '手动“开始守护”后，前台服务在后台安静工作；老人像平常一样说话即可。',
      items: [
        '只有点过“开始守护”后，样例口述才会生效；未开始时只提示不采集。',
        '样例模式明确标注，不调用真实 GPT，只用于走通演示链路。',
        '六个样例覆盖：修灯提醒、说已修好、拒绝分享、摔倒求助、不相关、闲聊。'
      ],
      kicker: '先点“开始守护”，再点任意样例口述，然后切到“子女端 · 提醒”查看结果。'
    },
    timeline: {
      title: '老人端 · 本机记录',
      desc: '完整逐句文字 + 起止时间只写入这台手机的 SQLite；不会上传，也不会发给子女。',
      items: [
        '每段记录都有起止时间与逐句时间轴，方便回看老人原话。',
        '隐私句会被完整转写，但不会进入给子女的摘要。',
        '“修好了 / 拒绝分享 / 摔倒求助”等事件会留下本机记录。'
      ],
      kicker: '本页只读；对应的本地表是 transcript_segments + transcript_lines。'
    },
    settings: {
      title: '连接与模型设置',
      desc: '真实手机与电脑连接同一 Wi-Fi；GPT-6.3 由老人端 App 直连，不经过后端代理。',
      items: [
        '服务端地址填电脑的局域网 IP 和端口（如 http://192.168.1.163:8000）。',
        'GPT endpoint / 模型 ID / API Key 只保存在手机本机，不写入代码仓库。',
        '样例模式可在演示现场切换；本页输入值仅作设计示意。'
      ],
      kicker: '真实实现中这些配置写入 Android SharedPreferences，不打印日志。'
    },
    child: {
      title: '子女端 · 提醒',
      desc: '只展示摘要、类别、优先级、状态和时间，永不展示完整转写或音频。',
      items: [
        '新提醒到达时在顶部显示系统通知样式提醒；点击可收起。',
        '紧急求助使用红色紧急卡片和更高优先级通知；提示立即联系确认。',
        '“已跟进”只取消通知，提醒仍保留；老人说“修好了/别告诉”才关闭或撤销。'
      ],
      kicker: '先在老人端触发样例，再切到本页观察列表与通知。筛选可切换“全部 / 待跟进 / 已跟进”。'
    }
  };

  let sequence = 100;
  let toastTimer = null;

  function seedState() {
    return {
      screen: 'role',
      listening: false,
      sampleMode: true,
      childFilter: 'all',
      reminders: [{ ...SEED_REMINDER }],
      transcripts: SEED_TRANSCRIPTS.map((t) => ({ ...t, lines: t.lines.map((l) => ({ ...l })) })),
      notification: null,
      toast: null
    };
  }

  let state = seedState();

  /* ---------- tiny utilities ---------- */
  const esc = (value) => String(value ?? '').replace(/[&<>"']/g, (ch) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[ch]));

  function setToast(message, kind = '') {
    state.toast = { message, kind };
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(() => {
      state.toast = null;
      render();
    }, 3400);
  }

  /* ---------- inline icons ---------- */
  const waveLogo = (size = 22) => `<svg width="${size}" height="${size}" viewBox="0 0 30 30" fill="none" aria-hidden="true"><path d="M8.5 15c1.9 0 1.9-4 3.8-4s1.9 8 3.8 8 1.9-6 3.8-6 1.9 2 3.1 2" stroke="#fff" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const lockSvg = (size = 15) => `<svg width="${size}" height="${size}" viewBox="0 0 20 20" fill="none" aria-hidden="true"><rect x="4.2" y="8.6" width="11.6" height="8.2" rx="2.2" stroke="currentColor" stroke-width="1.6"/><path d="M6.8 8.4V6.5a3.2 3.2 0 0 1 6.4 0v1.9M10 12v1.8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/></svg>`;
  const micSvg = (size = 28) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M12 3a3.5 3.5 0 0 1 3.5 3.5v4a3.5 3.5 0 1 1-7 0v-4A3.5 3.5 0 0 1 12 3Z" stroke="currentColor" stroke-width="1.8"/><path d="M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M8.5 21h7" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>`;
  const personSvg = (size = 20) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><circle cx="12" cy="8" r="3.6" stroke="currentColor" stroke-width="1.8"/><path d="M4.8 20c.7-3.4 3.4-5.5 7.2-5.5s6.5 2.1 7.2 5.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>`;
  const bellSvg = (size = 20) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 8a6 6 0 0 0-12 0c0 7-2.5 7-2.5 8.5h17C20.5 15 18 15 18 8Z" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M9.5 19.5a2.6 2.6 0 0 0 5 0" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>`;
  const switchSvg = (size = 18) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M5 8h14M15 4l4 4-4 4M19 16H5M9 12l-4 4 4 4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const clockSvg = (size = 20) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><circle cx="12" cy="12" r="8.5" stroke="currentColor" stroke-width="1.8"/><path d="M12 7.5V12l3 2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const slidersSvg = (size = 20) => `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M5 7h8M17 7h2M5 17h2M11 17h8M5 12h12" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/><circle cx="15" cy="7" r="2" stroke="currentColor" stroke-width="1.8"/><circle cx="9" cy="17" r="2" stroke="currentColor" stroke-width="1.8"/></svg>`;
  const checkSvg = (size = 13) => `<svg width="${size}" height="${size}" viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M4 10.5l4 4 8-9" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg>`;
  const alertSvg = (size = 13) => `<svg width="${size}" height="${size}" viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M10 2.8l7.4 13.2H2.6L10 2.8Z" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"/><path d="M10 7.4v3.8M10 13.8h.01" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>`;
  const repairSvg = (size = 13) => `<svg width="${size}" height="${size}" viewBox="0 0 20 20" fill="none" aria-hidden="true"><path d="M12.8 3.2a4.2 4.2 0 0 0-5 5.4L3 13.4 5.6 16l4.8-4.8a4.2 4.2 0 0 0 5.4-5l-2.6 2.6-2.2-.4-.4-2.2 2.2-2.6Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round"/></svg>`;

  /* ---------- shared view pieces ---------- */
  function tabbar(active) {
    const items = [
      { key: 'elder', label: '守护', icon: micSvg(20) },
      { key: 'timeline', label: '记录', icon: clockSvg(20) },
      { key: 'settings', label: '设置', icon: slidersSvg(20) }
    ];
    return `<nav class="tabbar" aria-label="老人端导航">${items.map((item) => `
      <button type="button" class="tab ${active === item.key ? 'active' : ''}" data-go="${item.key}">${item.icon}<span>${item.label}</span></button>`).join('')}
    </nav>`;
  }

  function outcomeClass(transcript) {
    if (transcript.outcome === 'reminder') return 'reminder';
    if (transcript.outcome === 'urgent') return 'urgent';
    return '';
  }

  function transcriptText(transcript) {
    return transcript.lines.map((line) => line.text).join('');
  }

  /* ---------- screens ---------- */
  function renderRole() {
    return `<div class="view role-view">
      <div class="role-brandline">
        <div class="role-brand">
          <div class="role-logo">${waveLogo(22)}</div>
          <span class="role-brand-name">小安 V2</span>
        </div>
        <span class="role-version">静默语音守护</span>
      </div>
      <div class="role-title">
        <h1>小安在，<br><em>安静守护家。</em></h1>
        <p class="role-lead">不打扰日常，只在要紧时，<br>轻轻提醒家人。</p>
      </div>
      <div class="role-privacy">
        ${lockSvg(18)}
        <div><b>完整对话只留在这台手机</b><br>子女端只看摘要，不看全文。</div>
      </div>
      <div class="role-cards">
        <button type="button" class="role-card elder" data-go="elder">
          <div class="rc-top">
            <span class="rc-orb">${personSvg(20)}</span>
            <span class="role-tag">老人使用</span>
          </div>
          <h2>我是老人</h2>
          <p>开始守护 · 大字好操作<br>语音自动识别，不用打字</p>
          <span class="role-cta">进入老人端 <span aria-hidden="true">→</span></span>
        </button>
        <button type="button" class="role-card child" data-go="child">
          <div class="rc-top">
            <span class="rc-orb">${bellSvg(20)}</span>
            <span class="role-tag">家人使用</span>
          </div>
          <h2>我是子女</h2>
          <p>接收提醒 · 只看摘要<br>不错过安全求助</p>
          <span class="role-cta">进入子女端 <span aria-hidden="true">→</span></span>
        </button>
      </div>
      <div class="role-foot">
        <span><span class="real-dot"></span>两台真实 Android 手机 · 同一 Wi-Fi 演示</span>
        <button type="button" class="text-link" data-go="settings">连接设置</button>
      </div>
    </div>`;
  }

  function renderElder() {
    const listening = state.listening;
    const samples = [
      ['lamp', '客厅灯坏了', '含隐私句 · 正常提醒', ''],
      ['fixed', '灯已经修好了', '关闭活动提醒', ''],
      ['deny', '灯的事别告诉小杰', '拒绝分享 · 撤销提醒', ''],
      ['fall', '我摔倒了，起不来', '安全求助 · URGENT', 'danger'],
      ['neighbor', '邻居家的灯坏了', '不相关 · IGNORE', ''],
      ['chat', '今天吃了面', '闲聊 · IGNORE', '']
    ];
    return `<div class="view elder-view">
      <header class="view-head">
        <div><p class="eyebrow">老人端 · 静默守护</p><h1>${listening ? '小安在听' : '小安在等你'}</h1></div>
        <button type="button" class="icon-btn" data-go="role" aria-label="切换角色">${switchSvg(18)}</button>
      </header>
      <div class="scroll-area">
        <section class="guard-card ${listening ? 'on' : 'off'}">
          <div class="guard-top">
            <span class="guard-pill"><span class="pulse"></span>${listening ? '安静守护中' : '守护已暂停'}</span>
            <span class="guard-time">${listening ? '已守护 02:14:08' : '随时可以开始'}</span>
          </div>
          <div class="guard-main">
            <div class="mic-orb" aria-hidden="true">${micSvg(28)}</div>
            <div class="guard-text">
              <h2>${listening ? '您说，小安记着' : '点一下，开始守护'}</h2>
              <p>${listening ? '像平常一样说话就好，不用对着手机操作。' : '只会在你手动开启后工作，随时可以暂停。'}</p>
            </div>
          </div>
          <div class="guard-note">${lockSvg(13)} 只存文字到这台手机 · 音频处理完即删</div>
          <button type="button" class="btn-primary" data-action="toggle-listen">${listening ? '暂停守护' : '开始守护'}</button>
        </section>
        <div class="service-chip">${bellSvg(12)} ${listening ? '前台服务运行中 · 已显示常驻通知' : '开始守护后显示常驻通知'}</div>

        <section class="block">
          <div class="section-head">
            <h2>模拟口述并上报</h2>
            <span class="sample-badge ${state.sampleMode ? '' : 'off'}">${state.sampleMode ? '样例模式' : '样例模式已关闭'}</span>
          </div>
          <p class="section-note">${!listening ? '先点上方“开始守护”，再模拟口述。' : (state.sampleMode ? '样例模式不调用真实 GPT，只用于走通演示链路。' : '真实音频将直连 GPT；以下按钮仍用于原型流程演示。')}</p>
          <div class="sample-grid ${listening ? '' : 'paused'}">
            ${samples.map(([key, title, sub, kind]) => `<button type="button" class="sample-btn ${kind}" data-sample="${key}">${esc(title)}<small>${esc(sub)}</small></button>`).join('')}
          </div>
        </section>

        <section class="block">
          <div class="section-head"><h2>本机最近记录</h2><button type="button" class="link-btn" data-go="timeline">查看全部</button></div>
          ${state.transcripts.slice(0, 2).map((t) => `<div class="recent-card">
            <span class="recent-time">${esc(t.time)}</span>
            <div><p class="recent-text">${esc(transcriptText(t))}</p><span class="recent-outcome ${outcomeClass(t)}">${esc(t.outcomeLabel)}</span></div>
          </div>`).join('')}
        </section>
      </div>
      ${tabbar('elder')}
    </div>`;
  }

  function renderTimeline() {
    const items = state.transcripts;
    return `<div class="view timeline-view">
      <header class="view-head">
        <div><p class="eyebrow">老人端 · 本机记录</p><h1>说过的话，<br>都在这里</h1></div>
        <span class="head-aside">${lockSvg(12)} 仅本机</span>
      </header>
      <div class="scroll-area">
        <div class="privacy-banner">${lockSvg(14)}<div>完整文字只保存在这台手机，不会上传给后端，也不会发给子女。</div></div>
        <div class="day-label">今天 · 12 月 18 日 <span>共 ${items.length} 段</span></div>
        ${items.map((t) => `<article class="timeline-card">
          <div class="timeline-rail"><span class="timeline-dot ${t.outcome === 'urgent' ? 'urgent' : ''}"></span><span class="timeline-line"></span></div>
          <div class="timeline-body">
            <div class="timeline-meta"><b>${esc(t.time)}</b><span>${esc(t.range)}</span></div>
            ${t.lines.map((line) => `<div class="timeline-line-row"><span class="timeline-time">${esc(line.t)}</span><span>${esc(line.text)}</span></div>`).join('')}
            <span class="timeline-outcome ${outcomeClass(t)}">${esc(t.outcomeLabel)}</span>
          </div>
        </article>`).join('')}
      </div>
      ${tabbar('timeline')}
    </div>`;
  }

  function renderSettings() {
    return `<div class="view settings-view">
      <header class="view-head">
        <div><p class="eyebrow">老人端 · 连接与模型</p><h1>设置</h1></div>
        <button type="button" class="icon-btn" data-go="role" aria-label="切换角色">${switchSvg(18)}</button>
      </header>
      <div class="scroll-area">
        <div class="settings-banner">真实手机与电脑连接同一 Wi-Fi；服务端地址填电脑的局域网 IP，不要填 10.0.2.2（模拟器地址）。</div>
        <section class="form-card">
          <h2>局域网后端</h2>
          <label class="field">服务端地址
            <input type="url" value="http://192.168.1.163:8000" spellcheck="false" aria-label="服务端地址">
          </label>
          <div class="two-col">
            <label class="field">老人端 Token
              <input type="text" value="elder-demo-token" spellcheck="false" aria-label="老人端 Token">
            </label>
            <label class="field">子女端 Token
              <input type="text" value="family-demo-token" spellcheck="false" aria-label="子女端 Token">
            </label>
          </div>
          <div class="helper">示例地址仅用于原型示意；演示时替换为实际电脑的局域网 IP。</div>
        </section>
        <section class="form-card">
          <h2>GPT-6.3 直连</h2>
          <label class="field">Endpoint
            <input type="url" value="" placeholder="https://…/v1/chat/completions" spellcheck="false" aria-label="GPT Endpoint">
          </label>
          <div class="two-col">
            <label class="field">模型 ID
              <input type="text" value="gpt-6.3" spellcheck="false" aria-label="模型 ID">
            </label>
            <label class="field">API Key
              <input type="password" value="••••••••••••" aria-label="API Key">
            </label>
          </div>
          <div class="helper">API Key 只保存在这台手机，不写入代码仓库、不打印日志。</div>
        </section>
        <section class="form-card">
          <div class="switch-row">
            <div><b>样例模式</b><span>不调用真实 GPT，使用模拟口述与本地规则。</span></div>
            <button type="button" class="switch ${state.sampleMode ? 'on' : ''}" data-action="toggle-sample" role="switch" aria-checked="${state.sampleMode}" aria-label="样例模式"></button>
          </div>
        </section>
        <div class="settings-actions">
          <button type="button" class="btn-primary" data-action="save-settings">保存设置</button>
          <button type="button" class="btn-text" data-go="role">切换角色</button>
        </div>
      </div>
      ${tabbar('settings')}
    </div>`;
  }

  function statusLabel(item) {
    return item.status === 'FOLLOWED_UP' ? '已跟进' : '待跟进';
  }

  function categoryLabel(category) {
    if (category === 'REPAIR') return '修灯';
    if (category === 'URGENT') return '安全求助';
    return '其他';
  }

  function renderReminderCard(item) {
    const urgent = item.priority === 'URGENT' || item.category === 'URGENT';
    const done = item.status === 'FOLLOWED_UP';
    const badge = urgent ? '紧急 · 安全求助' : (item.category === 'REPAIR' ? '修灯提醒' : '其他提醒');
    return `<article class="reminder-card ${urgent ? 'urgent' : ''} ${done ? 'done' : ''}">
      <div class="reminder-top">
        <span class="reminder-badge ${urgent ? 'urgent' : 'normal'}">${urgent ? alertSvg(11) : repairSvg(11)} ${badge}</span>
        <span class="reminder-status ${item.status}">${statusLabel(item)}</span>
      </div>
      <p class="reminder-summary">${esc(item.summary)}</p>
      <div class="reminder-meta"><span>${categoryLabel(item.category)}</span><span class="sep">·</span><span>${esc(item.time)}</span><span class="sep">·</span><span>来自老人端</span></div>
      ${urgent ? `<div class="urgent-tip">${alertSvg(13)}<span>可能的安全求助，请立即联系确认；情况紧急请拨打 120。小安不做医疗诊断。</span></div>` : ''}
      ${done
        ? `<div class="done-note">${checkSvg(13)} 已跟进 · 通知已取消，提醒仍保留</div>`
        : `<button type="button" class="btn-follow" data-follow="${esc(item.id)}">${checkSvg(13)} 已跟进</button>`}
    </article>`;
  }

  function emptyState(filter, total) {
    let title = '现在没有需要提醒的事';
    let desc = '有新情况时，小安会第一时间通知你。';
    if (filter === 'open' && total > 0) {
      title = '待跟进的提醒都处理完了';
      desc = '已跟进的提醒仍保留在“已跟进”里。';
    } else if (filter === 'followed') {
      title = '还没有已跟进的提醒';
      desc = total > 0 ? '点击提醒卡片上的“已跟进”后会出现在这里。' : '有新情况时，小安会第一时间通知你。';
    }
    return `<div class="empty-state">
      <div class="empty-art">${bellSvg(30)}</div>
      <h2>${title}</h2>
      <p>${desc}</p>
    </div>`;
  }

  function renderChild() {
    const filter = state.childFilter;
    const all = state.reminders;
    const visible = all.filter((item) => {
      if (filter === 'all') return true;
      if (filter === 'open') return item.status === 'OPEN';
      return item.status === 'FOLLOWED_UP';
    });
    const filterBtn = (key, label) => `<button type="button" class="filter-btn ${filter === key ? 'active' : ''}" data-filter="${key}">${label}</button>`;
    return `<div class="view child-view">
      <header class="view-head">
        <div><p class="eyebrow">子女端 · 提醒</p><h1>家里的小安提醒</h1></div>
        <button type="button" class="icon-btn" data-go="role" aria-label="切换角色">${switchSvg(18)}</button>
      </header>
      <div class="scroll-area">
        <div class="conn-strip"><span class="dot"></span><span><b>实时连接中</b> · 正在接收提醒</span><span class="spacer"></span><span class="mask-pill">只看摘要</span></div>
        <div class="filter-tabs">${filterBtn('all', '全部')}${filterBtn('open', '待跟进')}${filterBtn('followed', '已跟进')}</div>
        ${visible.length ? visible.map(renderReminderCard).join('') : emptyState(filter, all.length)}
        <div class="privacy-foot">${lockSvg(11)} 小安只提供摘要 · 完整对话留在老人手机</div>
      </div>
    </div>`;
  }

  function renderHeadsUp(notification) {
    return `<button type="button" class="heads-up ${notification.urgent ? 'urgent' : ''}" data-action="dismiss-notification" aria-label="点击收起通知">
      <span class="heads-up-icon">${notification.urgent ? '急' : '安'}</span>
      <span class="heads-up-main"><b>${esc(notification.title)}</b><span>${esc(notification.body)}</span></span>
      <span class="heads-up-time">${esc(notification.time || '现在')}</span>
    </button>`;
  }

  function overlayHtml() {
    const hasTabs = ['elder', 'timeline', 'settings'].includes(state.screen);
    let html = '';
    if (state.screen === 'child' && state.notification) html += renderHeadsUp(state.notification);
    if (state.toast) html += `<div class="toast ${hasTabs ? 'above-tabs' : ''} ${state.toast.kind || ''}">${esc(state.toast.message)}</div>`;
    return html;
  }

  const RENDERERS = {
    role: renderRole,
    elder: renderElder,
    timeline: renderTimeline,
    settings: renderSettings,
    child: renderChild
  };

  function updateChrome() {
    phoneScreen.dataset.screen = state.screen;
    for (const btn of navBtns) btn.classList.toggle('active', btn.dataset.nav === state.screen);
    const note = NOTES[state.screen] || NOTES.role;
    notesEl.innerHTML = `<div class="panel-eyebrow">SCREEN NOTES</div>
      <h3>${esc(note.title)}</h3>
      <p>${esc(note.desc)}</p>
      <ul>${note.items.map((item) => `<li>${esc(item)}</li>`).join('')}</ul>
      <div class="note-kicker">${esc(note.kicker)}</div>`;
  }

  function render() {
    const renderer = RENDERERS[state.screen] || renderRole;
    app.innerHTML = renderer() + overlayHtml();
    updateChrome();
  }

  /* ---------- interactions ---------- */
  function navigate(screen) {
    if (!RENDERERS[screen]) return;
    state.screen = screen;
    state.toast = null;
    render();
  }

  function applySample(kind) {
    const sample = SAMPLES[kind];
    if (!sample) return;
    if (!state.listening) {
      setToast('请先点上方“开始守护”，再模拟口述', 'warn');
      render();
      return;
    }
    state.transcripts.unshift({
      id: `t-${++sequence}`,
      time: '刚刚',
      range: sample.range,
      lines: sample.lines.map((l) => ({ ...l })),
      outcome: sample.outcome,
      outcomeLabel: sample.outcomeLabel
    });

    if (sample.reminder) {
      // 设计原型里的初始提醒只是展示用示例数据；第一次模拟出提醒时替换它，
      // 避免演示时同一条修灯提醒看起来重复。真实后端仍按不同时间片生成不同提醒。
      state.reminders = state.reminders.filter((item) => !(item.demo && item.status === 'OPEN'));
      const reminder = {
        id: `r-${++sequence}`,
        category: sample.reminder.category,
        summary: sample.reminder.summary,
        priority: sample.reminder.priority,
        status: 'OPEN',
        time: '刚刚',
        urgent: sample.reminder.urgent
      };
      state.reminders.unshift(reminder);
      state.notification = {
        urgent: reminder.urgent,
        title: reminder.urgent ? '小安 · 紧急提醒' : '小安 · 提醒',
        body: reminder.summary,
        time: '现在'
      };
    } else if (sample.outcome === 'resolved' || sample.outcome === 'deny') {
      state.reminders = state.reminders.filter((item) => item.status !== 'OPEN');
      state.notification = null;
    }
    setToast(sample.toast, sample.toastKind || '');
    render();
  }

  function followUp(id) {
    const item = state.reminders.find((r) => r.id === id);
    if (!item || item.status === 'FOLLOWED_UP') return;
    item.status = 'FOLLOWED_UP';
    state.notification = null;
    setToast('已跟进 · 通知已取消，提醒仍保留');
    render();
  }

  function toggleListen() {
    state.listening = !state.listening;
    setToast(state.listening ? '已开始守护 · 可以模拟口述了' : '已暂停守护');
    render();
  }

  function toggleSampleMode() {
    state.sampleMode = !state.sampleMode;
    setToast(state.sampleMode ? '样例模式已开启' : '样例模式已关闭（原型仍用样例演示）');
    render();
  }

  document.addEventListener('click', (event) => {
    const target = event.target instanceof Element ? event.target : null;
    if (!target) return;

    const nav = target.closest('[data-nav]');
    if (nav) { navigate(nav.dataset.nav); return; }

    const sample = target.closest('[data-sample]');
    if (sample) { applySample(sample.dataset.sample); return; }

    const follow = target.closest('[data-follow]');
    if (follow) { followUp(follow.dataset.follow); return; }

    const filter = target.closest('[data-filter]');
    if (filter) { state.childFilter = filter.dataset.filter; render(); return; }

    const go = target.closest('[data-go]');
    if (go) { navigate(go.dataset.go); return; }

    const action = target.closest('[data-action]');
    if (action) {
      const name = action.dataset.action;
      if (name === 'toggle-listen') toggleListen();
      else if (name === 'dismiss-notification') { state.notification = null; render(); }
      else if (name === 'toggle-sample') toggleSampleMode();
      else if (name === 'save-settings') { setToast('设置已保存（原型示意，不连接真实服务）'); render(); }
      return;
    }

    if (target.closest('#reset-demo')) {
      if (toastTimer) clearTimeout(toastTimer);
      state = seedState();
      render();
    }
  });

  /* ---------- boot / query presets (also used by screenshots) ---------- */
  function applyQuery() {
    const params = new URLSearchParams(window.location.search);
    if (params.get('capture') === '1') document.body.classList.add('capture');
    if (params.get('screen') && RENDERERS[params.get('screen')]) state.screen = params.get('screen');
    if (params.get('state') === 'listen') state.listening = true;
    if (params.get('sample') === '0') state.sampleMode = false;
    const seed = params.get('seed');
    if (seed === 'urgent') {
      state.reminders = [{
        id: 'r-seed-urgent',
        category: 'URGENT',
        summary: '老人端检测到可能的安全求助，请立即联系确认。',
        priority: 'URGENT',
        status: 'OPEN',
        time: '今天 09:41',
        urgent: true,
        demo: true
      }];
    } else if (seed === 'empty') {
      state.reminders = [];
    } else if (seed === 'followed') {
      state.reminders = [{ ...SEED_REMINDER, status: 'FOLLOWED_UP' }];
    }
    const notify = params.get('notify');
    if (notify === '1' || notify === 'urgent') {
      const urgent = notify === 'urgent' || state.reminders.some((r) => r.priority === 'URGENT' || r.category === 'URGENT');
      state.notification = urgent
        ? { urgent: true, title: '小安 · 紧急提醒', body: '老人端检测到可能的安全求助，请立即联系确认。', time: '现在' }
        : { urgent: false, title: '小安 · 提醒', body: '家里可能需要修灯，方便时联系确认。', time: '现在' };
    }
    if (['open', 'followed'].includes(params.get('filter'))) state.childFilter = params.get('filter');
  }

  applyQuery();
  render();
})();
