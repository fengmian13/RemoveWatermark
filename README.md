# RemoveWatermark — 短视频去水印解析工具

前后端分离项目，支持解析抖音、小红书、快手等平台的视频和图集，获取无水印资源链接。

## 项目结构

```
RemoveWatermark/
├── backend/          # Spring Boot 后端 (Java 11)
├── frontend/         # Vue 3 + Vite 前端
└── demojava.txt      # 原始解析逻辑参考
```

## 技术栈

| 层级 | 技术 |
|------|------|
| 后端 | Spring Boot 2.7、Jsoup、Fastjson2 |
| 前端 | Vue 3、TypeScript、Vite 5 |

## 快速启动

### 环境要求

- JDK 11+
- Maven 3.8+
- Node.js 18+

### 启动后端

```bash
cd backend
mvn spring-boot:run
```

后端默认运行在 `http://localhost:8080`

### 启动前端

```bash
cd frontend
npm install
npm run dev
```

前端默认运行在 `http://localhost:5173`，已配置代理转发 `/api` 到后端。

## API 接口

### POST /api/parse

解析分享链接或分享文本。

**请求体：**

```json
{
  "text": "7.43 复制打开抖音 https://v.douyin.com/xxxxx/"
}
```

**成功响应：**

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "title": "视频标题",
    "nickName": "作者昵称",
    "type": 1,
    "videoUrl": "https://..."
  }
}
```

`type` 字段：`1` = 视频，`2` = 图集（此时返回 `imageList` 数组）。

### GET /api/health

健康检查接口。

## 支持平台

- 抖音（视频 / 图集）
- 小红书（视频 / 图集）
- 快手（视频 / 图集）

## 免责声明

本项目仅供学习交流使用，请勿用于商业用途。使用本工具解析的内容版权归原作者所有。
