<script setup>
import { computed, onMounted, ref } from 'vue'

const sources = ref([])
const selectedIndex = ref(0)
const loading = ref(true)
const failed = ref(false)
const entryUrl = ref('')
const preview = ref(null)
const collecting = ref(false)
const saving = ref(false)
const errorMessage = ref('')
const statusMessage = ref('')
const displayedSource = computed(GetDisplayedSource)

/** 无入参，优先返回待核对的试采结果，平时返回当前选中的来源。 */
function GetDisplayedSource() {
  if (preview.value) {
    return preview.value.source
  }
  return sources.value[selectedIndex.value]
}

/** 输入接口返回的入口和公告，按入口、栏目整理为页面使用的列表并返回。 */
function GroupNotices(board) {
  const sourcesByUrl = new Map()
  // 先保留配置中的入口，即使暂时还没有采集到公告，也能选择该标签。
  for (const url of board.sources) {
    sourcesByUrl.set(url, { url, modules: new Map(), count: 0 })
  }
  // 按接口的日期顺序把每条公告放进对应的入口和栏目，保留历史来源。
  for (const notice of board.notices) {
    if (!sourcesByUrl.has(notice.sourceUrl)) {
      sourcesByUrl.set(notice.sourceUrl, { url: notice.sourceUrl, modules: new Map(), count: 0 })
    }
    const source = sourcesByUrl.get(notice.sourceUrl)
    const moduleName = notice.moduleName
    if (!source.modules.has(moduleName)) {
      source.modules.set(moduleName, [])
    }
    source.modules.get(moduleName).push(notice)
    source.count += 1
  }
  return Array.from(sourcesByUrl.values())
}

/** 输入库里的详情地址，返回可打开的网址；旧数据里的空值或其他协议只按文字显示。 */
function GetDetailHref(url) {
  if (typeof url === 'string' && /^https?:\/\//i.test(url)) {
    return url
  }
  return undefined
}

/** 无入参，读取 SQLite 公告查询接口并更新当前页面，无返回值。 */
async function LoadBoard() {
  loading.value = true
  failed.value = false
  try {
    const response = await fetch('/api/notices')
    if (!response.ok) {
      throw new Error('读取公告失败')
    }
    const board = await response.json()
    sources.value = GroupNotices(board)
    selectedIndex.value = 0
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}

onMounted(LoadBoard)

/** 无入参，提交列表网址，成功后切换到临时预览，无返回值。 */
async function PreviewSource() {
  if (collecting.value || preview.value) {
    return
  }
  errorMessage.value = ''
  statusMessage.value = ''
  collecting.value = true
  try {
    const response = await fetch('/api/notices/preview', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: entryUrl.value.trim() })
    })
    const data = await response.json()
    if (!response.ok) {
      errorMessage.value = data.message || '试采失败，请稍后重试。'
      if (response.status === 409) {
        await LoadBoard()
        SelectSource(entryUrl.value.trim())
      }
      return
    }
    const grouped = GroupNotices({ sources: [data.url], notices: data.notices })
    preview.value = { id: data.previewId, source: grouped[0] }
  } catch {
    errorMessage.value = '无法读取试采结果，请检查后端服务。'
  } finally {
    collecting.value = false
  }
}

/** 输入完整入口地址，选中对应标签，无返回值。 */
function SelectSource(url) {
  // 提交后按地址重新定位，避免入口顺序变化时选错标签。
  for (const [index, source] of sources.value.entries()) {
    if (source.url === url) {
      selectedIndex.value = index
      return
    }
  }
}

/** 无入参，用本次试采编号请求确认，成功后选中新来源，无返回值。 */
async function ConfirmPreview() {
  if (saving.value || !preview.value) {
    return
  }
  saving.value = true
  errorMessage.value = ''
  try {
    const response = await fetch('/api/notices/preview/' + preview.value.id + '/confirm', { method: 'POST' })
    const data = await response.json()
    if (!response.ok) {
      if (response.status === 410) {
        preview.value = null
      }
      errorMessage.value = data.message || '确认失败，请稍后重试。'
      return
    }
    sources.value = GroupNotices(data)
    SelectSource(preview.value.source.url)
    preview.value = null
    entryUrl.value = ''
    statusMessage.value = '已保存公告并加入定时检测。'
  } catch {
    errorMessage.value = '未能获取确认结果，请刷新页面查看。'
  } finally {
    saving.value = false
  }
}

/** 无入参，退出此次预览并保留输入的网址，方便修改后重新试采，无返回值。 */
async function CancelPreview() {
  const previewId = preview.value.id
  preview.value = null
  errorMessage.value = ''
  try {
    await fetch('/api/notices/preview/' + previewId, { method: 'DELETE' })
  } catch {
    // 未确认的预览只在后端会话中暂存，会话过期后会自动释放。
  }
}
</script>

<template>
  <header class="masthead">
    <div class="masthead-inner">
      <div class="page-title">
        <span class="paper-mark" aria-hidden="true"></span>
        <h1>考试公告</h1>
      </div>
      <p v-if="!loading && !failed" class="source-total">公告来源 <strong>{{ sources.length }}</strong></p>
    </div>
  </header>

  <main class="board" :aria-busy="loading">
    <form v-if="!failed && !loading && !preview" class="source-form" @submit.prevent="PreviewSource">
      <label for="entry-url">公告列表页网址</label>
      <div class="source-input">
        <input id="entry-url" v-model="entryUrl" type="url" required
               placeholder="https://…" :disabled="collecting" autocomplete="url" spellcheck="false">
        <button type="submit" :disabled="collecting || !entryUrl.trim()">
          {{ collecting ? '试采中…' : '开始试采' }}
        </button>
      </div>
      <p v-if="collecting" role="status">正在读取栏目和详情链接，请稍候…</p>
      <p v-else-if="statusMessage" role="status">{{ statusMessage }}</p>
    </form>
    <div v-if="preview" class="preview-bar">
      <div>
        <h2>试采结果</h2>
        <p>{{ preview.source.url }}</p>
      </div>
      <div class="preview-actions">
        <button type="button" class="secondary" :disabled="saving" @click="CancelPreview">取消</button>
        <button type="button" :disabled="saving" @click="ConfirmPreview">
          {{ saving ? '正在保存…' : '确认并加入定时检测' }}
        </button>
      </div>
    </div>
    <p v-if="errorMessage" class="error-message" role="alert">{{ errorMessage }}</p>
    <div v-if="loading" class="state" role="status">正在读取公告…</div>
    <div v-else-if="failed" class="state" role="alert">
      <h2>公告加载失败</h2>
      <button type="button" @click="LoadBoard">重新加载</button>
    </div>
    <div v-else-if="!displayedSource && !collecting" class="state">
      <span class="empty-paper" aria-hidden="true"></span>
      <h2>暂无公告来源</h2>
      <p>粘贴公告列表页网址，先核对试采结果，确认后加入定时检测。</p>
    </div>
    <template v-else-if="displayedSource">
      <fieldset v-if="!preview" class="source-picker">
        <legend>采集来源</legend>
        <div class="source-tabs">
          <!-- 每个采集入口显示一个标签；原生单选按钮支持方向键切换。 -->
          <label v-for="(source, index) in sources" :key="source.url" class="source-tab">
            <input v-model="selectedIndex" type="radio" name="source" :value="index">
            <span>{{ source.url }}</span>
          </label>
        </div>
      </fieldset>
      <section class="content" aria-label="所选来源的公告">
        <div class="section-heading">
          <h2>栏目公告</h2>
          <span>{{ displayedSource.modules.size }} 个栏目 · {{ displayedSource.count }} 条公告</span>
        </div>
        <div v-if="displayedSource.count === 0" class="state">
          <h3>该来源暂无公告</h3>
          <p>采集结果入库后，重新打开此页即可查看。</p>
        </div>
        <!-- 每个栏目独立显示，顺序与该栏最新一条公告的发布日期一致。 -->
        <section v-for="[moduleName, notices] in displayedSource.modules" :key="moduleName" class="module">
          <header class="module-header">
            <h3>{{ moduleName || '未标注栏目' }}</h3>
            <span>{{ notices.length }} 条</span>
          </header>
          <ul class="notices">
            <!-- 同栏目的公告逐条列出，保留完整的详情地址和发布日期。 -->
            <li v-for="notice in notices" :key="notice.url" class="notice">
              <a :href="GetDetailHref(notice.url)" target="_blank" rel="noopener noreferrer">
                <strong>{{ notice.title }}</strong>
                <span class="notice-url">{{ notice.url }}</span>
              </a>
              <span class="notice-date">
                <span class="date-label">发布日期</span>
                <time v-if="notice.publishedAt" :datetime="notice.publishedAt">{{ notice.publishedAt }}</time>
                <span v-else>日期未知</span>
              </span>
            </li>
          </ul>
        </section>
      </section>
    </template>
  </main>
</template>
