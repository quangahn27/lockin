// Config plugin: ký bản release theo CÁCH QUEN THUỘC của React Native
// (giống hướng dẫn trên StackOverflow và reactnative.dev; DESIGN.md quyết định #24).
//
// Cách quen thuộc gồm 4 bước:
//   1. Keystore đặt ở android/app/lockin-release.keystore
//   2. Mật khẩu + alias để trong ~/.gradle/gradle.properties (nằm ngoài repo):
//        LOCKIN_RELEASE_STORE_FILE=lockin-release.keystore
//        LOCKIN_RELEASE_KEY_ALIAS=lockin
//        LOCKIN_RELEASE_STORE_PASSWORD=...
//        LOCKIN_RELEASE_KEY_PASSWORD=...
//      (Hướng dẫn gốc dùng tên MYAPP_RELEASE_*; "MYAPP" là chỗ để điền tên app.
//       Dùng LOCKIN_ để không đụng biến của dự án khác trong cùng file gradle.properties.)
//   3. android/app/build.gradle có khối signingConfigs.release đọc 4 biến trên
//   4. Build: cd android && ./gradlew assembleRelease   (hoặc `yarn build:apk`, chỉ build cho chip arm64)
//
// Vì sao vẫn cần plugin này? Dự án dùng Expo: `yarn native:prebuild` (expo prebuild --clean)
// XÓA SẠCH thư mục android/ rồi sinh lại từ app.json. Nếu không có plugin, sau mỗi lần prebuild:
//   - khối signingConfigs trong build.gradle bị mất;
//   - file keystore trong android/app bị XÓA.
// Plugin tự làm lại 2 việc đó:
//   a. chèn khối signingConfigs.release vào android/app/build.gradle;
//   b. chép keystore từ BẢN SAO LƯU GỐC ~/.lockin-keystore/lockin-release.keystore vào android/app/.
//
// Thiếu keystore hoặc thiếu biến trong gradle.properties: bản debug (`yarn android`) vẫn build
// bình thường, còn bản release BÁO LỖI (không ký bằng khóa debug, không tạo APK chưa ký).

const fs = require('fs');
const os = require('os');
const path = require('path');
const { withAppBuildGradle, withDangerousMod } = require('expo/config-plugins');

const MARKER = '// [LockIn] release signing';
const KEYSTORE_NAME = 'lockin-release.keystore';
const KEYSTORE_BACKUP = path.join(os.homedir(), '.lockin-keystore', KEYSTORE_NAME);

const RELEASE_SIGNING_CONFIG = `signingConfigs {
        ${MARKER}: các biến LOCKIN_RELEASE_* nằm trong ~/.gradle/gradle.properties
        release {
            if (project.hasProperty('LOCKIN_RELEASE_STORE_FILE')) {
                storeFile file(LOCKIN_RELEASE_STORE_FILE)
                storePassword LOCKIN_RELEASE_STORE_PASSWORD
                keyAlias LOCKIN_RELEASE_KEY_ALIAS
                keyPassword LOCKIN_RELEASE_KEY_PASSWORD
            }
        }`;

// Thiếu biến ký thì Gradle KHÔNG báo lỗi mà lặng lẽ tạo app-release-unsigned.apk (không cài được).
// Đoạn này dừng build release ngay từ đầu, kèm lời giải thích. Bản debug không bị ảnh hưởng.
const MISSING_GUARD = `// [LockIn] Thiếu biến ký thì DỪNG build release (không tạo APK chưa ký).
gradle.taskGraph.whenReady { graph ->
    if (graph.hasTask(':app:packageRelease') && !project.hasProperty('LOCKIN_RELEASE_STORE_FILE')) {
        throw new GradleException("[LockIn] Thiếu các biến LOCKIN_RELEASE_* trong ~/.gradle/gradle.properties, không ký được APK release. Xem plugins/withReleaseSigning.js")
    }
}

`;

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

  // 2. Thêm khối signingConfigs.release (đứng trước khối debug có sẵn).
  if (!out.includes('signingConfigs {')) {
    throw new Error('[withReleaseSigning] Không tìm thấy khối signingConfigs trong app/build.gradle');
  }
  out = out.replace('signingConfigs {', RELEASE_SIGNING_CONFIG);

  // 3. Chặn build release khi thiếu biến ký (đặt ngay trước khối android { }).
  if (!/^android \{/m.test(out)) {
    throw new Error('[withReleaseSigning] Không tìm thấy khối "android {" trong app/build.gradle');
  }
  out = out.replace(/^android \{/m, `${MISSING_GUARD}android {`);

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
            'Bản debug vẫn build được, nhưng bản release sẽ báo lỗi cho tới khi có keystore ở android/app/.',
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
