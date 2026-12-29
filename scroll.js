(function () {
  try {
    // 粉丝列表弹窗存在时，滚动弹窗自己的容器到底部（触发加载更多）
    var box = document.querySelector('[data-e2e="user-fans-container"]');
    if (box) {
      box.scrollTop = box.scrollHeight;
      var links = box.querySelectorAll('a[href*="/user/"]');
      if (links.length) {
        try { links[links.length - 1].scrollIntoView({ block: 'end' }); } catch (e) {}
      }
      return 'box';
    }
    // 兜底：滚动整页
    window.scrollBy(0, 1500);
    var as = document.querySelectorAll('a[href*="/user/"]');
    if (as.length) {
      try { as[as.length - 1].scrollIntoView({ block: 'end' }); } catch (e) {}
    }
    window.scrollBy(0, 900);
  } catch (e) {}
  return '1';
})();
