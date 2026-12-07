Pod::Spec.new do |s|
  s.name             = 'sg_stt'
  s.version          = '0.1.0'
  s.summary          = 'On-device whisper.cpp transcription bridge for Scribe Goblin.'
  s.description      = 'Flutter bridge for the pinned whisper.cpp transcription engine.'
  s.homepage         = 'https://github.com/Sharkelot/scribe-goblin'
  s.license          = { :type => 'MIT' }
  s.author           = { 'Scribe Goblin' => 'owner@example.invalid' }
  s.source           = { :path => '.' }
  s.source_files     = 'Classes/**/*'
  s.dependency 'Flutter'
  s.platform = :ios, '17.0'
  s.frameworks = 'AVFoundation', 'Accelerate', 'Metal', 'MetalKit'
  s.pod_target_xcconfig = {
    'HEADER_SEARCH_PATHS' => '$(inherited) "$(DERIVED_FILE_DIR)/sg_whisper_src/include" "$(DERIVED_FILE_DIR)/sg_whisper_src/ggml/include"'
  }
  s.user_target_xcconfig = { 'OTHER_LDFLAGS' => '$(inherited) -force_load "$(PODS_CONFIGURATION_BUILD_DIR)/libsg_whisper.a"' }
  s.script_phase = {
    :name => 'Build pinned whisper.cpp',
    :execution_position => :before_compile,
    :script => <<-'SCRIPT'
set -eu
SRC="$DERIVED_FILE_DIR/sg_whisper_src"
BUILD="$DERIVED_FILE_DIR/sg_whisper_build"
ARCHIVE="$PODS_CONFIGURATION_BUILD_DIR/libsg_whisper.a"
REV=d1be6fde11ac6e0407606b4e42fe72d34add8037
if [ ! -d "$SRC/.git" ]; then git clone --filter=blob:none https://github.com/ggml-org/whisper.cpp.git "$SRC"; fi
git -C "$SRC" fetch --depth 1 origin "$REV"
git -C "$SRC" checkout --detach "$REV"
test "$(git -C "$SRC" rev-parse HEAD)" = "$REV"
git -C "$SRC" submodule update --init --recursive
cmake -S "$SRC" -B "$BUILD" -G Xcode -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$SDKROOT" -DCMAKE_OSX_ARCHITECTURES="$ARCHS" -DCMAKE_OSX_DEPLOYMENT_TARGET="$IPHONEOS_DEPLOYMENT_TARGET" -DCMAKE_C_FLAGS=-fvisibility=hidden -DCMAKE_CXX_FLAGS=-fvisibility=hidden -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_SERVER=OFF -DGGML_NATIVE=OFF -DGGML_METAL=ON -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DBUILD_SHARED_LIBS=OFF
cmake --build "$BUILD" --config Release --target whisper
mkdir -p "$(dirname "$ARCHIVE")"
LIB_COUNT=$(find "$BUILD" \( -name 'libwhisper.a' -o -name 'libggml*.a' \) | wc -l | tr -d ' ')
test "$LIB_COUNT" -ge 2
find "$BUILD" \( -name 'libwhisper.a' -o -name 'libggml*.a' \) -print0 | xargs -0 xcrun libtool -static -o "$ARCHIVE"
xcrun nm -gU "$ARCHIVE" | grep -q '_whisper_version$'
    SCRIPT
  }
end
