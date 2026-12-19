import { api, post } from './auth/api.js';

const RETENTION_DAYS = 30;

function pad2(num) {
  return String(num).padStart(2, '0');
}

function formatDateTime(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}`;
}

function formatDateOnly(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

function addDays(date, days) {
  const next = new Date(date.getTime());
  next.setDate(next.getDate() + days);
  return next;
}

function createInitialState() {
  const users = {
    'U-1001': { uid: 'U-1001', name: '林同學', account: '01157001@email.ntou.edu.tw' },
    'U-1002': { uid: 'U-1002', name: '陳小明', account: '01157002@email.ntou.edu.tw' },
    'U-1003': { uid: 'U-1003', name: '張小華', account: '01157003@email.ntou.edu.tw' },
    'U-1004': { uid: 'U-1004', name: '王美美', account: '01157004@email.ntou.edu.tw' },
    'U-1005': { uid: 'U-1005', name: '李大維', account: '01157005@email.ntou.edu.tw' },
  };

  const reports = [
    {
      id: 'RPT-2026-001',
      category: '商品描述不實',
      status: 'pending',
      warningDecision: 'undecided',
      reporterUid: 'U-1001',
      reportedUid: 'U-1002',
      targetLabel: '商品：二手 iPad Air 第五代（64G）',
      createdAt: '2026-12-18 14:20',
      completedAt: null,
      scheduledDeleteAt: null,
      reason: '賣家於商品頁標註「電池健康度 98%、螢幕無刮傷」，實際面交檢查發現螢幕右側有明顯裂痕且無法正常觸控，與刊登描述嚴重不符。',
      evidence: '附面交現場照片 2 張與站內聊天紀錄截圖。',
    },
    {
      id: 'RPT-2026-002',
      category: '違規商品刊登',
      status: 'pending',
      warningDecision: 'undecided',
      reporterUid: 'U-1004',
      reportedUid: 'U-1003',
      targetLabel: '商品：未拆封處方用藥與保健品組',
      createdAt: '2026-12-18 11:05',
      completedAt: null,
      scheduledDeleteAt: null,
      reason: '該賣家刊登含醫療處方成分之藥品，違反校園交易平台禁止販售藥品與管制物品之規範。',
      evidence: '商品編號 #P-88412，外盒標示為處方用藥。',
    },
    {
      id: 'RPT-2026-003',
      category: '惡意棄標 / 爽約',
      status: 'pending',
      warningDecision: 'warn',
      reporterUid: 'U-1005',
      reportedUid: 'U-1002',
      targetLabel: '訂單：#ORD-20261217-09',
      createdAt: '2026-12-17 19:42',
      completedAt: null,
      scheduledDeleteAt: null,
      reason: '得標後約定於海大圖書館前兩次面交皆未現身，且已讀不回訊息超過 48 小時，導致商品無法正常交易。',
      evidence: '競標紀錄 #AUC-309 與約定時間對話紀錄。',
    },
    {
      id: 'RPT-2026-004',
      category: '不當言詞騷擾',
      status: 'completed',
      warningDecision: 'warn',
      reporterUid: 'U-1002',
      reportedUid: 'U-1005',
      targetLabel: '賣家評價回覆區',
      createdAt: '2026-12-16 21:15',
      completedAt: '2026-12-17 10:30',
      scheduledDeleteAt: '2027-01-16',
      reason: '對方於交易評價留言區留下人身攻擊與侮辱性字眼，影響校園交易秩序。',
      evidence: '評價編號 #REV-5521。',
    },
    {
      id: 'RPT-2026-005',
      category: '疑似詐騙誘導外部交易',
      status: 'completed',
      warningDecision: 'no_warn',
      reporterUid: 'U-1003',
      reportedUid: 'U-1004',
      targetLabel: '商品：Switch 遊戲片組合',
      createdAt: '2026-12-15 16:30',
      completedAt: '2026-12-16 09:15',
      scheduledDeleteAt: '2027-01-15',
      reason: '買家誤解賣家提供之面交地點地圖連結，經查證無誘導外部付款情形。',
      evidence: '聊天紀錄完整截圖，確認為校園面交位置分享。',
    },
  ];

  return {
    users,
    reports,
    statusFilter: 'all',
    searchQuery: '',
    activeReportId: '',
  };
}

let state = createInitialState();

const dom = {
  userButton: document.getElementById('user-button'),
  memberLabel: document.getElementById('member-label'),
  settingButton: document.getElementById('setting-button'),
  logoutButton: document.getElementById('logout-button'),
  authMessage: document.getElementById('auth-message'),
  sidebarPendingBadge: document.getElementById('sidebar-pending-badge'),
  notice: document.getElementById('admin-demo-notice'),
  reportsTotalBadge: document.getElementById('reports-total-badge'),
  statusFilterGroup: document.getElementById('report-status-filter-group'),
  searchInput: document.getElementById('report-search-input'),
  reportsList: document.getElementById('reports-list'),
  reportsEmpty: document.getElementById('reports-empty'),
  sidebarResetBtn: document.getElementById('sidebar-reset-demo-btn'),
  topResetBtn: document.getElementById('top-reset-demo-btn'),
  modalReportId: document.getElementById('modal-report-id'),
  modalReportStatusBadge: document.getElementById('modal-report-status-badge'),
  modalReportWarningBadge: document.getElementById('modal-report-warning-badge'),
  modalReportTime: document.getElementById('modal-report-time'),
  modalReportCategory: document.getElementById('modal-report-category'),
  modalReportTarget: document.getElementById('modal-report-target'),
  modalReportReporter: document.getElementById('modal-report-reporter'),
  modalReportReported: document.getElementById('modal-report-reported'),
  modalReportReason: document.getElementById('modal-report-reason'),
  modalReportEvidence: document.getElementById('modal-report-evidence'),
  modalRetentionInfo: document.getElementById('modal-retention-info'),
  modalCompletedAt: document.getElementById('modal-completed-at'),
  modalScheduledDeleteAt: document.getElementById('modal-scheduled-delete-at'),
  modalWarnBtn: document.getElementById('modal-warn-btn'),
  modalNoWarnBtn: document.getElementById('modal-no-warn-btn'),
  modalCompleteBtn: document.getElementById('modal-complete-btn'),
};

const reportDetailModal = new window.bootstrap.Modal(document.getElementById('reportDetailModal'));

async function setupAdminTopBar() {
  try {
    const { user } = await api('/api/auth/me');
    if (user?.role === 'ADMIN') {
      window.location.replace('./admin.html');
      return;
    }
    if (user?.account) {
      const account = document.createElement('span');
      const nickname = document.createElement('span');
      account.textContent = account.title = `帳號　${user.account}`;
      nickname.textContent = nickname.title = `暱稱　${user.displayName || user.account}`;
      dom.memberLabel.replaceChildren(account, nickname);
      dom.userButton.setAttribute('aria-label', `${account.title}，${nickname.title}，會員選單`);
    }
  } catch {
    // Demo 模式離線或未登入時保留預設管理員顯示，不導向登入頁
  }

  dom.settingButton?.addEventListener('click', () => {
    // 沿用 initTop.js 設定按鈕既有行為
  });

  dom.logoutButton?.addEventListener('click', async () => {
    dom.logoutButton.disabled = true;
    try {
      await post('/api/auth/logout');
      window.location.replace('./login.html');
    } catch (error) {
      dom.authMessage.textContent = error.message || '登出失敗';
      dom.authMessage.hidden = false;
      dom.logoutButton.disabled = false;
    }
  });
}

function formatUserLabel(uid) {
  const user = state.users[uid];
  return user ? `${user.name}（${user.uid} / ${user.account}）` : uid;
}

function getWarningMeta(decision) {
  if (decision === 'warn') {
    return {
      text: '記警告',
      badgeClass: 'badge bg-danger-subtle text-danger-emphasis border border-danger-subtle',
    };
  }
  if (decision === 'no_warn') {
    return {
      text: '不記警告',
      badgeClass: 'badge bg-secondary-subtle text-secondary-emphasis border border-secondary-subtle',
    };
  }
  return {
    text: '尚未決定是否記警告',
    badgeClass: 'badge bg-light text-secondary border',
  };
}

function getStatusMeta(status) {
  if (status === 'completed') {
    return {
      text: '處理完',
      badgeClass: 'badge bg-success-subtle text-success-emphasis border border-success-subtle',
    };
  }
  return {
    text: '待處理',
    badgeClass: 'badge bg-warning-subtle text-warning-emphasis border border-warning-subtle',
  };
}

function showNotice(message, type = 'info') {
  dom.notice.className = `alert alert-${type}`;
  dom.notice.textContent = message;
  dom.notice.hidden = false;
}

function createEl(tag, className, text) {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (text !== undefined) el.textContent = text;
  return el;
}

function renderBadges() {
  const pendingCount = state.reports.filter((r) => r.status === 'pending').length;
  dom.sidebarPendingBadge.textContent = String(pendingCount);
  dom.reportsTotalBadge.textContent = `${state.reports.length} 件`;
}

function getFilteredReports() {
  const q = state.searchQuery.trim().toLowerCase();
  return state.reports.filter((report) => {
    if (state.statusFilter !== 'all' && report.status !== state.statusFilter) return false;
    if (!q) return true;
    const haystack = [
      report.id,
      report.category,
      report.targetLabel,
      report.reason,
      formatUserLabel(report.reporterUid),
      formatUserLabel(report.reportedUid),
    ]
      .join(' ')
      .toLowerCase();
    return haystack.includes(q);
  });
}

function renderReports() {
  renderBadges();
  const filtered = getFilteredReports();
  dom.reportsList.replaceChildren();

  if (filtered.length === 0) {
    dom.reportsEmpty.hidden = false;
    return;
  }
  dom.reportsEmpty.hidden = true;

  filtered.forEach((report) => {
    const isCompleted = report.status === 'completed';
    const statusMeta = getStatusMeta(report.status);
    const warningMeta = getWarningMeta(report.warningDecision);

    const card = createEl('article', 'card border admin-report-card');
    const body = createEl('div', 'card-body');

    const header = createEl('div', 'd-flex justify-content-between align-items-start flex-wrap gap-2 mb-2');
    const titleGroup = createEl('div', 'd-flex align-items-center flex-wrap gap-2');
    titleGroup.append(
      createEl('span', 'fw-bold', report.id),
      createEl('span', statusMeta.badgeClass, statusMeta.text),
      createEl('span', warningMeta.badgeClass, warningMeta.text),
      createEl('span', 'badge bg-secondary-subtle text-secondary-emphasis', report.category)
    );
    header.append(titleGroup, createEl('span', 'text-muted small', report.createdAt));

    const meta = createEl('div', 'row g-2 small text-muted mb-2');
    const colReporter = createEl('div', 'col-12 col-md-4');
    colReporter.append(document.createTextNode('檢舉人：'), createEl('span', 'text-dark fw-medium', formatUserLabel(report.reporterUid)));

    const colReported = createEl('div', 'col-12 col-md-4');
    colReported.append(document.createTextNode('被檢舉人：'), createEl('span', 'text-danger fw-semibold', formatUserLabel(report.reportedUid)));

    const colTarget = createEl('div', 'col-12 col-md-4');
    colTarget.append(document.createTextNode('檢舉對象：'), createEl('span', 'text-dark', report.targetLabel));
    meta.append(colReporter, colReported, colTarget);

    const reasonP = createEl('p', 'mb-3 small text-secondary admin-demo-prewrap', report.reason);
    body.append(header, meta, reasonP);

    if (isCompleted) {
      const retentionBox = createEl(
        'div',
        'alert alert-secondary py-2 px-3 small mb-3 d-flex justify-content-between align-items-center flex-wrap gap-2'
      );
      retentionBox.append(
        createEl('span', '', `完成時間：${report.completedAt}｜預計刪除日期：${report.scheduledDeleteAt}`),
        createEl('span', 'badge bg-secondary-subtle text-secondary-emphasis', '處理完後 30 天自動刪除')
      );
      body.appendChild(retentionBox);
    }

    const actions = createEl('div', 'd-flex flex-wrap align-items-center gap-2');
    const detailBtn = createEl('button', 'btn btn-outline-primary btn-sm', '檢視內容');
    detailBtn.type = 'button';
    detailBtn.addEventListener('click', () => openReportDetail(report.id));
    actions.appendChild(detailBtn);

    if (!isCompleted) {
      const warnBtn = createEl(
        'button',
        report.warningDecision === 'warn' ? 'btn btn-danger btn-sm' : 'btn btn-outline-danger btn-sm',
        '記警告'
      );
      warnBtn.type = 'button';
      warnBtn.addEventListener('click', () => setWarningDecision(report.id, 'warn'));

      const noWarnBtn = createEl(
        'button',
        report.warningDecision === 'no_warn' ? 'btn btn-secondary btn-sm' : 'btn btn-outline-secondary btn-sm',
        '不記警告'
      );
      noWarnBtn.type = 'button';
      noWarnBtn.addEventListener('click', () => setWarningDecision(report.id, 'no_warn'));

      const completeBtn = createEl('button', 'btn btn-success btn-sm ms-auto', '設為處理完');
      completeBtn.type = 'button';
      completeBtn.disabled = report.warningDecision === 'undecided';
      if (completeBtn.disabled) {
        completeBtn.title = '請先選擇「記警告」或「不記警告」';
      }
      completeBtn.addEventListener('click', () => completeReport(report.id));

      actions.append(warnBtn, noWarnBtn, completeBtn);
    }

    body.appendChild(actions);
    card.appendChild(body);
    dom.reportsList.appendChild(card);
  });
}

function syncModalWithReport(report) {
  const isCompleted = report.status === 'completed';
  const statusMeta = getStatusMeta(report.status);
  const warningMeta = getWarningMeta(report.warningDecision);

  dom.modalReportId.textContent = report.id;
  dom.modalReportStatusBadge.className = statusMeta.badgeClass;
  dom.modalReportStatusBadge.textContent = statusMeta.text;
  dom.modalReportWarningBadge.className = warningMeta.badgeClass;
  dom.modalReportWarningBadge.textContent = warningMeta.text;
  dom.modalReportTime.textContent = report.createdAt;
  dom.modalReportCategory.textContent = report.category;
  dom.modalReportTarget.textContent = report.targetLabel;
  dom.modalReportReporter.textContent = formatUserLabel(report.reporterUid);
  dom.modalReportReported.textContent = formatUserLabel(report.reportedUid);
  dom.modalReportReason.textContent = report.reason;
  dom.modalReportEvidence.textContent = report.evidence || '無補充資訊';

  dom.modalRetentionInfo.hidden = !isCompleted;
  if (isCompleted) {
    dom.modalCompletedAt.textContent = report.completedAt || '—';
    dom.modalScheduledDeleteAt.textContent = report.scheduledDeleteAt || '—';
  }

  dom.modalWarnBtn.hidden = isCompleted;
  dom.modalNoWarnBtn.hidden = isCompleted;
  dom.modalCompleteBtn.hidden = isCompleted;

  if (!isCompleted) {
    dom.modalWarnBtn.className = report.warningDecision === 'warn' ? 'btn btn-danger btn-sm' : 'btn btn-outline-danger btn-sm';
    dom.modalNoWarnBtn.className = report.warningDecision === 'no_warn' ? 'btn btn-secondary btn-sm' : 'btn btn-outline-secondary btn-sm';
    dom.modalCompleteBtn.disabled = report.warningDecision === 'undecided';
  }
}

function openReportDetail(reportId) {
  const report = state.reports.find((r) => r.id === reportId);
  if (!report) return;
  state.activeReportId = report.id;
  syncModalWithReport(report);
  reportDetailModal.show();
}

function setWarningDecision(reportId, decision) {
  const report = state.reports.find((r) => r.id === reportId);
  if (!report || report.status === 'completed') return;
  report.warningDecision = decision;
  renderReports();
  if (state.activeReportId === report.id) syncModalWithReport(report);
  showNotice(
    `已將檢舉案件 ${report.id} 標記為「${decision === 'warn' ? '記警告' : '不記警告'}」，現在可設為「處理完」。`,
    'info'
  );
}

function completeReport(reportId) {
  const report = state.reports.find((r) => r.id === reportId);
  if (!report || report.status === 'completed' || report.warningDecision === 'undecided') return;

  const now = new Date();
  report.status = 'completed';
  report.completedAt = formatDateTime(now);
  report.scheduledDeleteAt = formatDateOnly(addDays(now, RETENTION_DAYS));

  renderReports();
  if (state.activeReportId === report.id) syncModalWithReport(report);
  showNotice(
    `檢舉案件 ${report.id} 已設為「處理完」，預計於 ${report.scheduledDeleteAt} 自動刪除（處理完後 30 天自動刪除）。`,
    'success'
  );
}

function updateFilterButtons(activeFilter) {
  state.statusFilter = activeFilter;
  dom.statusFilterGroup.querySelectorAll('button[data-status-filter]').forEach((btn) => {
    const isActive = btn.dataset.statusFilter === activeFilter;
    btn.className = isActive ? 'btn btn-primary btn-sm' : 'btn btn-outline-secondary btn-sm';
  });
}

function resetDemoState() {
  state = createInitialState();
  dom.searchInput.value = '';
  updateFilterButtons('all');
  renderReports();
  showNotice('已重設所有 Demo 模擬檢舉資料。', 'info');
}

dom.statusFilterGroup.addEventListener('click', (event) => {
  const btn = event.target.closest('button[data-status-filter]');
  if (!btn) return;
  updateFilterButtons(btn.dataset.statusFilter);
  renderReports();
});

dom.searchInput.addEventListener('input', () => {
  state.searchQuery = dom.searchInput.value;
  renderReports();
});

dom.modalWarnBtn.addEventListener('click', () => {
  if (state.activeReportId) setWarningDecision(state.activeReportId, 'warn');
});

dom.modalNoWarnBtn.addEventListener('click', () => {
  if (state.activeReportId) setWarningDecision(state.activeReportId, 'no_warn');
});

dom.modalCompleteBtn.addEventListener('click', () => {
  if (state.activeReportId) {
    completeReport(state.activeReportId);
    reportDetailModal.hide();
  }
});

dom.sidebarResetBtn.addEventListener('click', resetDemoState);
dom.topResetBtn.addEventListener('click', resetDemoState);

setupAdminTopBar();
renderReports();
