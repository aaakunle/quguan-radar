(function () {
  try {
    // 桌面版个人主页没有“粉丝”Tab：点顶部资料区的“粉丝 N”统计会弹出粉丝列表（触发 follower/list 请求）
    var el = document.querySelector('[data-e2e="user-info-fans"]');
    if (el) {
      el.click();
      return '1';
    }
  } catch (e) {}
  return '0';
})();
