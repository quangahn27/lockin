// Config plugin: giữ giao diện hệ thống của LockIn luôn TỐI, kể cả khi điện thoại để chế độ sáng
// (DESIGN 8: nền AMOLED đen).
//
// Vì sao cần? Theme mặc định của Expo là "DayNight" (sáng/tối theo máy). Khi máy để chế độ SÁNG:
//   - Android phủ một lớp TRẮNG mờ lên thanh 3 nút điều hướng ở đáy màn hình ("navigation bar
//     contrast"), thành một dải xám sáng dưới thanh tab đen;
//   - hộp thoại hệ thống (ví dụ "Nhập bản sao lưu?") hiện nền trắng.
//
// Plugin sửa theme AppTheme trong android/app/src/main/res/values/styles.xml (prebuild tự áp dụng,
// KHÔNG sửa tay thư mục android/):
//   1. parent = Theme.AppCompat.NoActionBar: theme tối cố định → hộp thoại nền tối;
//   2. enforceNavigationBarContrast = false (Android 10+): bỏ lớp phủ trắng, thanh điều hướng trong suốt,
//      nhìn xuyên xuống nền đen của thanh tab;
//   3. windowLightNavigationBar = false (Android 8.1+): nút điều hướng màu TRẮNG trên nền đen.

const { AndroidConfig, withAndroidStyles } = require('expo/config-plugins');

const { Styles } = AndroidConfig;

module.exports = function withDarkSystemBars(config) {
  return withAndroidStyles(config, (cfg) => {
    const group = Styles.getAppThemeGroup();
    let xml = cfg.modResults;

    const theme = Styles.getStyleParent(xml, group);
    if (theme) theme.$.parent = 'Theme.AppCompat.NoActionBar';

    xml = Styles.assignStylesValue(xml, {
      add: true,
      name: 'android:enforceNavigationBarContrast',
      value: 'false',
      targetApi: '29',
      parent: group,
    });
    xml = Styles.assignStylesValue(xml, {
      add: true,
      name: 'android:windowLightNavigationBar',
      value: 'false',
      targetApi: '27',
      parent: group,
    });

    cfg.modResults = xml;
    return cfg;
  });
};
