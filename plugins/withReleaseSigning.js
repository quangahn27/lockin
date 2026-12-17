// Config plugin: ký bản release GIỐNG HỆT câu trả lời StackOverflow quen thuộc
// (https://stackoverflow.com/a/46170797; DESIGN.md quyết định #24):
//
//   1. Keystore đặt ở android/app/my-release-key.keystore
//   2. Mật khẩu + alias để trong ~/.gradle/gradle.properties (nằm ngoài repo):
//        MYAPP_RELEASE_STORE_FILE=my-release-key.keystore
//        MYAPP_RELEASE_KEY_ALIAS=lockin            ← alias THẬT của keystore
//        MYAPP_RELEASE_STORE_PASSWORD=...
//        MYAPP_RELEASE_KEY_PASSWORD=...
//   3. android/app/build.gradle có khối signingConfigs.release y hệt mẫu
//   4. Build: cd android && ./gradlew assembleRelease
//      (`yarn build:apk` là cùng lệnh đó, chỉ build cho chip arm64 nên APK nhỏ hơn)
//      → android/app/build/outputs/apk/release/app-release.apk
//
// Vì sao vẫn cần plugin này? Dự án dùng Expo: `yarn native:prebuild` (expo prebuild --clean)
// XÓA SẠCH thư mục android/ rồi sinh lại từ app.json. Nếu không có plugin, sau mỗi lần prebuild:
//   - khối signingConfigs trong build.gradle bị mất;
//   - file keystore trong android/app bị XÓA.
// Plugin tự làm lại 2 việc đó:
//   a. chèn khối signingConfigs.release (bước 3) vào android/app/build.gradle;
//   b. chép keystore từ BẢN SAO LƯU GỐC ~/.lockin-keystore/lockin-release.keystore
//      thành android/app/my-release-key.keystore (bước 1).
//
// Lưu ý: thiếu 4 biến ở bước 2 thì Gradle KHÔNG báo lỗi mà tạo app-release-unsigned.apk
// (không cài được). Gặp file tên "unsigned" nghĩa là thiếu biến trong ~/.gradle/gradle.properties.

const fs = require('fs');
const os = require('os');
const path = require('path');
const { withAppBuildGradle, withDangerousMod } = require('expo/config-plugins');

const KEYSTORE_NAME = 'my-release-key.keystore';
const KEYSTORE_BACKUP = path.join(os.homedir(), '.lockin-keystore', 'lockin-release.keystore');

// Khối ký, y hệt mẫu trên StackOverflow.
const RELEASE_SIGNING_CONFIG = `signingConfigs {
        release {
            if (project.hasProperty('MYAPP_RELEASE_STORE_FILE')) {
                storeFile file(MYAPP_RELEASE_STORE_FILE)
                storePassword MYAPP_RELEASE_STORE_PASSWORD
                keyAlias MYAPP_RELEASE_KEY_ALIAS
                keyPassword MYAPP_RELEASE_KEY_PASSWORD
            }
        }`;

function applySigning(contents) {
  // Đã chèn rồi thì không chèn lần hai.
  if (contents.includes("project.hasProperty('MYAPP_RELEASE_STORE_FILE')")) return contents;

  let out = contents;

  // 1. Bản release dùng signingConfigs.release thay vì khóa debug mặc định.
  //    (Làm bước này TRƯỚC bước 2, vì bước 2 cũng thêm một khối "release {".)
  const releaseTypeRegex = /(buildTypes \{[\s\S]*?release \{[\s\S]*?)signingConfig signingConfigs\.debug/;
  if (!releaseTypeRegex.test(out)) {
    throw new Error('[withReleaseSigning] Không tìm thấy dòng signingConfig của buildTypes.release trong app/build.gradle');
  }
  out = out.replace(releaseTypeRegex, '$1signingConfig signingConfigs.release');

  // 2. Thêm khối signingConfigs.release (đứng trước khối debug có sẵn của Expo).
  if (!out.includes('signingConfigs {')) {
    throw new Error('[withReleaseSigning] Không tìm thấy khối signingConfigs trong app/build.gradle');
  }
  out = out.replace('signingConfigs {', RELEASE_SIGNING_CONFIG);

  return out;
}

// a. Chèn khối ký vào android/app/build.gradle.
function withSigningConfig(config) {
  return withAppBuildGradle(config, (cfg) => {
    if (cfg.modResults.language !== 'groovy') {
      throw new Error('[withReleaseSigning] Chỉ hỗ trợ app/build.gradle viết bằng Groovy');
    }
    cfg.modResults.contents = applySigning(cfg.modResults.contents);
    return cfg;
  });
}

// b. Chép keystore từ bản sao lưu vào android/app/ (prebuild --clean vừa xóa mất nó).
function withReleaseKeystore(config) {
  return withDangerousMod(config, [
    'android',
    async (cfg) => {
      const dest = path.join(cfg.modRequest.platformProjectRoot, 'app', KEYSTORE_NAME);
      if (fs.existsSync(dest)) return cfg; // đã có sẵn (prebuild không --clean): giữ nguyên, không ghi đè
      if (!fs.existsSync(KEYSTORE_BACKUP)) {
        console.warn(
          `[withReleaseSigning] Không thấy bản sao lưu ${KEYSTORE_BACKUP}. ` +
            `Bản debug vẫn build được; muốn build release thì đặt keystore vào android/app/${KEYSTORE_NAME}.`,
        );
        return cfg;
      }
      fs.copyFileSync(KEYSTORE_BACKUP, dest);
      fs.chmodSync(dest, 0o600); // chỉ chủ máy đọc được
      return cfg;
    },
  ]);
}

module.exports = function withReleaseSigning(config) {
  return withReleaseKeystore(withSigningConfig(config));
};
