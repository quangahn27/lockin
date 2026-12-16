// Config plugin: ký bản release bằng keystore RIÊNG của LockIn.
//
// Vì sao cần plugin? Thư mục android/ do `expo prebuild` sinh lại mỗi lần,
// nên không được sửa tay (quy tắc 3 trong DESIGN.md). Plugin này chèn cấu hình ký
// vào android/app/build.gradle mỗi khi prebuild chạy.
//
// Keystore và mật khẩu nằm NGOÀI repo, trong thư mục ~/.lockin-keystore/:
//   lockin-release.keystore   – file khóa (mất file này = không cập nhật đè được nữa)
//   signing.properties        – storeFile, storePassword, keyAlias, keyPassword
//
// Nếu thiếu thư mục trên: bản debug (`yarn android`) vẫn build bình thường,
// còn bản release (`yarn build:apk`) sẽ BÁO LỖI thay vì lặng lẽ ký bằng khóa debug.

const { withAppBuildGradle } = require('expo/config-plugins');

const MARKER = '// [LockIn] release signing';

const HEADER = `${MARKER}
// Đọc thông tin ký từ ~/.lockin-keystore/signing.properties (nằm ngoài repo).
def lockinSigningFile = new File(System.getProperty("user.home"), ".lockin-keystore/signing.properties")
def lockinSigning = new Properties()
if (lockinSigningFile.exists()) {
    lockinSigningFile.withInputStream { lockinSigning.load(it) }
}

`;

const RELEASE_SIGNING_CONFIG = `signingConfigs {
        release {
            // [LockIn] Chỉ điền khi có file signing.properties; nếu thiếu, build release sẽ báo lỗi.
            if (lockinSigningFile.exists()) {
                storeFile new File(lockinSigningFile.parentFile, lockinSigning['storeFile'])
                storePassword lockinSigning['storePassword']
                keyAlias lockinSigning['keyAlias']
                keyPassword lockinSigning['keyPassword']
            }
        }`;

function applySigning(contents) {
  if (contents.includes(MARKER)) return contents; // đã chèn rồi, không chèn lần hai

  let out = contents;

  // 1. Bản release dùng signingConfigs.release thay vì khóa debug mặc định.
  //    (Làm bước này TRƯỚC bước 2, vì bước 2 cũng thêm một khối "release {".)
  const releaseTypeRegex = /(buildTypes \{[\s\S]*?release \{[\s\S]*?)signingConfig signingConfigs\.debug/;
  if (!releaseTypeRegex.test(out)) {
    throw new Error('[withReleaseSigning] Không tìm thấy dòng signingConfig của buildTypes.release trong app/build.gradle');
  }
  out = out.replace(releaseTypeRegex, '$1signingConfig signingConfigs.release');

  // 2. Thêm khối signingConfigs.release.
  if (!out.includes('signingConfigs {')) {
    throw new Error('[withReleaseSigning] Không tìm thấy khối signingConfigs trong app/build.gradle');
  }
  out = out.replace('signingConfigs {', RELEASE_SIGNING_CONFIG);

  // 3. Đọc file signing.properties ở đầu, trước khối android { }.
  if (!/^android \{/m.test(out)) {
    throw new Error('[withReleaseSigning] Không tìm thấy khối "android {" trong app/build.gradle');
  }
  out = out.replace(/^android \{/m, `${HEADER}android {`);

  return out;
}

module.exports = function withReleaseSigning(config) {
  return withAppBuildGradle(config, (cfg) => {
    if (cfg.modResults.language !== 'groovy') {
      throw new Error('[withReleaseSigning] Chỉ hỗ trợ app/build.gradle viết bằng Groovy');
    }
    cfg.modResults.contents = applySigning(cfg.modResults.contents);
    return cfg;
  });
};
