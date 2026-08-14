# RemoveWatermark — 短视频去水印解析工具（纯前端分支）

本分支去掉 Spring Boot，只保留 Vue 3 前端。解析与媒体代理跑在 **Vite 内置 Node 中间件** 上（`dev` / `preview`），无需单独启动 Java 后端。

> 说明：浏览器无法直接请求抖音/小红书等页面（CORS、短链跳转、Referer 限制），因此解析逻辑虽写在前端仓库里，仍由 Vite 的 Node 进程代发请求。纯静态托管（如仅上传 `dist` 到 CDN）无法完成解析。

## 项目结构

```
RemoveWatermark/
├── frontend/               # 唯一需要运行的部分
│   ├── src/                # Vue 页面
│   └── server/             # 解析 + 代理（Vite 插件中间件）
└── backend/                # 旧 Java 实现（本分支可不启）
```

## 技术栈

| 部分 | 技术 |
|------|------|
| 界面 | Vue 3、TypeScript、Vite 5 |
| 解析/代理 | Vite Plugin Middleware（Node fetch） |

## 快速启动

### 环境要求

- Node.js 18+

### 启动

```bash
cd frontend
npm install
npm run dev
```

打开 `http://localhost:5174` 即可。

生产预览（静态资源 + 同一套 API）：

```bash
npm run build
npm run preview
```

## API（由 Vite 中间件提供）

与原先后端接口兼容：

- `POST /api/parse` — 解析分享链接
- `GET /api/proxy/image?url=...` — 图片代理
- `GET /api/proxy/video?url=...` — 视频代理
- `GET /api/health` — 健康检查

## 支持平台

- 抖音（视频 / 图集）
- 小红书（视频 / 图集）
- 快手（视频 / 图集）

## 免责声明

本项目仅供学习交流使用，请勿用于商业用途。使用本工具解析的内容版权归原作者所有。
