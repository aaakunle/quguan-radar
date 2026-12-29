(function () {
  try {
    var t = (document.body ? document.body.innerText : '').slice(0, 3000);
    return /请完成下列验证|验证后继续|拖动滑块|按住左边按钮/.test(t) ? '1' : '0';
  } catch (e) { return '0'; }
})();
