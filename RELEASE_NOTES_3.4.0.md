# 华灯 3.4.0

本次更新是华灯 3.4.0，加入了安全模式（对话救援）与对话兼容模式，接入 NovelAI 原生支持与自定义思考链，补齐新模型兼容，并合入了一批上游修复。

欢迎加入软件反馈/RP 欢乐 QQ 交流群 [【Rikkahub·华灯】（点击加群）](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651)，反馈问题可以更快回复，群里可享高速下载，获取免费公益模型等，欢迎加群体验。

## 更新内容

1. 增加安全模式（对话救援），可从桌面快捷方式进入数据救助，按对话列出消息并删除卡顿或造成闪退的消息、清空该对话节点，修复打不开的对话
2. 安全模式支持扫描并清除超大的设置数据
3. 增加对话兼容模式（整页 WebView），前端界面显示更好，华灯兼容模式恢复逐条卡片
4. 新增 NovelAI 原生接入：支持私有生图协议与 /oa/v1 文本接口，默认开启 Opus 免费额度保护
5. 新增全局自定义思考链标签，可在华灯设置里配置并隐藏原生思考窗
6. 主动消息与前台共用工具集，修复上游前缀缓存
7. 兼容 ChatGPT/Codex 新模型：客户端版本升到 0.177.4，gpt-6.x、sol 等模型可正常拉取
8. 兼容 Gemini 3/4 的 xhigh 推理档位
9. 网络设置新增强制 HTTP/1.1 开关，代理环境下长对话可用
10. 阿里云生图新增 happywan 视频模型，补通义图标匹配
11. MIMO 提供商补默认余额查询
12. 新增 Kimi 搜索服务
13. 修复落单代理字符导致会话打不开
14. 修复 Google 模型列表缺少字段时崩溃
15. 修复大段 Custom JS 脚本编辑时卡死
16. 修复导入大段系统提示词后切后台闪退
17. 正式版不再把对话内容写入 logcat
18. 修复助手详情页滚动时文本选择手柄浮在顶栏
19. 修复音量键翻页偶发失效
20. 修复 Web 端不遵守关闭 LaTeX 渲染的问题
21. 修复翻译提示词目标语言使用非英文语言名
22. 修复发送图片长边超限，上限降到 8000px，并限制多图总像素避免内存溢出
23. 修复 conversation_search 搜到其他助手的对话
24. 修复 Inkling 等模型被误认成百灵图标
25. 修复 OpenAI Realtime 听写停止时丢最后一句
26. Shell 工具新增 description 参数作为步骤标题
27. 技能删除按实际目录定位，改过名字的技能不再删不掉
28. 设置页在缺少通知权限时给出提示卡片
29. 语音输入录音期间保持屏幕常亮
30. Markdown 导出为每条消息写入时间
31. 可用模型面板支持手动刷新
32. 修复正则总开关不接管子项，导入预设默认关闭
33. 修复 VPN 下无法下载更新包，删除角色卡只留一个
34. 修复 Android 9/10 导入含 # 文件名附件的 DeepSeek 记录崩溃
35. 修复连接测试未使用模型的提供商重写配置
36. 媒体生成轮询间隔由 15 秒改为 5 秒
37. 合并了上游的各种Bug修复

华灯不会对上下文进行自动压缩，可放心使用。

感谢供应商[砂糖酒馆](https://ai.ota1245.top/) 对本软件的完善和更新支持，砂糖酒馆致力于提供稳定的 RP 模型！

## 💖 赞助商

| 图标 | 赞助商 | 说明 | 链接 |
|:---:|---|---|---|
| <img src="https://raw.githubusercontent.com/MiaoWuNYA/rikkahub-sillytavern-android/huadeng/docs/sponsors/shatang.png" width="56" height="56" alt="砂糖酒馆"/> | [**砂糖酒馆**](https://ai.ota1245.top/) | 致力于提供稳定的 RP 模型，对本软件的完善和更新提供支持 | [点击前往 →](https://ai.ota1245.top/) |
| <img src="https://raw.githubusercontent.com/MiaoWuNYA/rikkahub-sillytavern-android/huadeng/docs/sponsors/apophiscode.png" width="56" height="56" alt="ApophisCode"/> | [**ApophisCode**](https://www.apophiscode.com/r/rikkahub) | 本项目的 AI 能力由 ApophisCode 种子计划赞助，提供低价稳定的主流大模型 API 接入 | [点击前往 →](https://www.apophiscode.com/r/rikkahub) |
| 💬 | [**Rikkahub·华灯 QQ 交流群**](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) | 群号 1129035651：反馈问题更快回复，高速下载、免费公益模型 | [点击加群 →](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) |

感谢 ApophisCode 种子计划对开源项目提供 AI 支持。ApophisCode 提供低价稳定的主流大模型 API 接入。
