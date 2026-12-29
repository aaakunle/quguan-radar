(function () {
  // 浏览用户主页（mode=3）视口：980 宽桌面布局整体适配屏幕（每行 3 个作品，侧边栏/资料区完整显示），不做放大裁剪
  try {
    var m = document.querySelector('meta[name="viewport"]');
    if (!m) {
      m = document.createElement('meta');
      m.setAttribute('name', 'viewport');
      (document.head || document.documentElement).appendChild(m);
    }
    m.setAttribute('content', 'width=980');
  } catch (e) {}
})();
