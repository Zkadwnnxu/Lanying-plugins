# 澜映插件市场

应用默认读取 [market/catalog.json](market/catalog.json)。音乐扩展源码位于 music，使用 Koreplay 的 MobileExtension API。目录元数据来自 [Koreplay-site](https://github.com/ingriddaleusag-dotcom/Koreplay-site)，不包含上游安装包。

发布时将经过审核、使用澜映发布密钥签名的安装包放到 market/packages/插件ID/版本/架构/ 下。保留历史版本。使用 Python 3.11 或更新版本运行以下命令。

    python -B -m unittest -v
    python -B catalog.py

提交目录和安装包，通过 PR 合并后生效。生成器计算大小和 SHA-256，设备在安装阶段验证签名。空版本列表代表尚未发布。请勿上传密钥、凭据或测试包。

## 音乐

使用系统文件选择器导入本地音频，或粘贴有权访问的 HTTPS 直链、M3U 和 JSON 歌单。仅在手动导入时读取歌单，允许相对路径，最多 1000 首。重复 URL 更新元数据并保留收藏和播放记录。链接会存入本机曲库，请勿填写凭据。播放期间可切换到应用其他页面，退出进程后不保证继续播放。

JSON 格式示例（地址仅展示结构）

```json
{"tracks":[{"title":"标题","artist":"歌手","album":"专辑","url":"./track.wav","cover":"./cover.jpg"}]}
```
