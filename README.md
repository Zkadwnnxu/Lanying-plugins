# 澜映插件市场

应用默认读取 [market/catalog.json](market/catalog.json)。音乐扩展源码位于 music，使用 Koreplay 的 MobileExtension API。目录元数据来自 [Koreplay-site](https://github.com/ingriddaleusag-dotcom/Koreplay-site)，不包含上游安装包。

发布时将经过审核、使用澜映发布密钥签名的安装包放到 market/packages/插件ID/版本/架构/ 下。保留历史版本。使用 Python 3.11 或更新版本运行以下命令。

    python -B -m unittest -v
    python -B catalog.py

提交目录和安装包，通过 PR 合并后生效。生成器计算大小和 SHA-256，设备在安装阶段验证签名。空版本列表代表尚未发布。请勿上传密钥、凭据或测试包。
