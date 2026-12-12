(function () {
    if (window !== window.top || window.__tiebaLiteQrObserver || !document.body) return

    // 只处理百度页面上可见的成功提示。点击确认、正在登录或授权失败都不关闭。
    const success = /^(?:已?(?:扫码|确认|授权|网页)?登录成功|已成功登录|授权成功)(?:[！!。，,\s].*)?$/
    function check() {
        const lines = document.body.innerText.split(/[\r\n]+/)
        if (!lines.some(line => success.test(line.trim()))) return
        observer.disconnect()
        // 不传递网页正文、账号或登录链接。
        if (window.TiebaLiteQrResult) window.TiebaLiteQrResult.postMessage('confirmed')
        else window.close()
    }

    const observer = new MutationObserver(check)
    window.__tiebaLiteQrObserver = observer
    observer.observe(document.body, {
        subtree: true, childList: true, characterData: true,
        attributes: true, attributeFilter: ['class', 'style', 'hidden']
    })
    check()
})()
