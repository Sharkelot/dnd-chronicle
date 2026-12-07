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
    'HEADER_SEARCH_PATHS' => '$(inherited) "$(DERIVED_FILE_DIR)/sg_whisper_src/include" "$(DERIVED_FILE_DIR)/sg_whisper_src/ggml/include"',
    'OTHER_LDFLAGS' => '$(inherited) -force_load "$(CONFIGURATION_BUILD_DIR)/libsg_whisper.a"'
  }
  s.script_phase = {
    :name => 'Build pinned whisper.cpp',
    :execution_position => :before_compile,
    :output_files => ['$(CONFIGURATION_BUILD_DIR)/libsg_whisper.a'],
    :script => <<-'SCRIPT'
set -eu
SRC="$DERIVED_FILE_DIR/sg_whisper_src"
BUILD="$DERIVED_FILE_DIR/sg_whisper_build"
ARCHIVE="$CONFIGURATION_BUILD_DIR/libsg_whisper.a"
REV=d1be6fde11ac6e0407606b4e42fe72d34add8037
if [ ! -d "$SRC/.git" ]; then git clone --filter=blob:none https://github.com/ggml-org/whisper.cpp.git "$SRC"; fi
git -C "$SRC" fetch --depth 1 origin "$REV"
git -C "$SRC" checkout --detach "$REV"
test "$(git -C "$SRC" rev-parse HEAD)" = "$REV"
git -C "$SRC" submodule update --init --recursive
cat >> "$SRC/CMakeLists.txt" <<'CMAKE'
foreach(target ggml ggml-base ggml-cpu ggml-metal ggml-metal-impl)
  if(TARGET ${target})
    set_target_properties(${target} PROPERTIES C_VISIBILITY_PRESET hidden CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN YES)
  endif()
endforeach()
if(TARGET whisper)
  set_target_properties(whisper PROPERTIES C_VISIBILITY_PRESET default CXX_VISIBILITY_PRESET default VISIBILITY_INLINES_HIDDEN NO)
endif()
CMAKE
mkdir -p "$(dirname "$ARCHIVE")"
ARCHIVES=""
for ARCH in $ARCHS; do
  ARCH_BUILD="$BUILD/$ARCH"
  ARCHIVE_ARCH="${ARCHIVE%.a}-$ARCH.a"
  cmake -S "$SRC" -B "$ARCH_BUILD" -G Xcode -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$SDKROOT" -DCMAKE_OSX_ARCHITECTURES="$ARCH" -DCMAKE_OSX_DEPLOYMENT_TARGET="$IPHONEOS_DEPLOYMENT_TARGET" -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_SERVER=OFF -DGGML_NATIVE=OFF -DGGML_METAL=ON -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DBUILD_SHARED_LIBS=OFF
  cmake --build "$ARCH_BUILD" --config Release --target whisper
  LIB_COUNT=$(find "$ARCH_BUILD" \( -name 'libwhisper.a' -o -name 'libggml*.a' \) | wc -l | tr -d ' ')
  test "$LIB_COUNT" -ge 2
  find "$ARCH_BUILD" \( -name 'libwhisper.a' -o -name 'libggml*.a' \) -print0 | xargs -0 xcrun libtool -static -o "$ARCHIVE_ARCH"
  ARCHIVES="$ARCHIVES $ARCHIVE_ARCH"
done
xcrun lipo -create $ARCHIVES -output "$ARCHIVE"
for symbol in whisper_context_default_params whisper_free whisper_full whisper_full_default_params whisper_full_get_segment_text whisper_full_n_segments whisper_init_from_file_with_params whisper_version; do
  xcrun nm -gU "$ARCHIVE" | grep -q "_$symbol$"
done
    SCRIPT
  }
end
