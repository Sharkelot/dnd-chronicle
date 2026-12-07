Pod::Spec.new do |s|
  s.name             = 'sg_llama'
  s.version          = '0.1.0'
  s.summary          = 'Local llama.cpp notes engine bridge for Scribe Goblin.'
  s.description      = 'Flutter bridge for the pinned local notes engine.'
  s.homepage         = 'https://github.com/Sharkelot/scribe-goblin'
  s.license          = { :type => 'PolyForm Noncommercial 1.1.0', :file => '../../LICENSE' }
  s.author           = { 'Scribe Goblin' => 'owner@example.invalid' }
  s.source           = { :path => '.' }
  s.source_files     = 'Classes/**/*'
  s.dependency 'Flutter'
  s.platform = :ios, '17.0'
  s.frameworks = 'Accelerate', 'Metal', 'MetalKit'
  s.pod_target_xcconfig = {
    'HEADER_SEARCH_PATHS' => '$(inherited) "$(DERIVED_FILE_DIR)/sg_llama_src/include" "$(DERIVED_FILE_DIR)/sg_llama_src/ggml/include"',
    'OTHER_LDFLAGS' => '$(inherited) -force_load "$(CONFIGURATION_BUILD_DIR)/libsg_llama.a"'
  }
  s.script_phase = {
    :name => 'Build pinned llama.cpp',
    :execution_position => :before_compile,
    :output_files => ['$(CONFIGURATION_BUILD_DIR)/libsg_llama.a'],
    :script => <<-'SCRIPT'
set -eu
SRC="$DERIVED_FILE_DIR/sg_llama_src"
BUILD="$DERIVED_FILE_DIR/sg_llama_build"
ARCHIVE="$CONFIGURATION_BUILD_DIR/libsg_llama.a"
REV=845648f8a0a74c018feeb2209df046b16cb7522a
if [ ! -d "$SRC/.git" ]; then git clone --filter=blob:none https://github.com/ggml-org/llama.cpp.git "$SRC"; fi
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
if(TARGET llama)
  set_target_properties(llama PROPERTIES C_VISIBILITY_PRESET default CXX_VISIBILITY_PRESET default VISIBILITY_INLINES_HIDDEN NO)
endif()
CMAKE
mkdir -p "$(dirname "$ARCHIVE")"
ARCHIVES=""
for ARCH in $ARCHS; do
  ARCH_BUILD="$BUILD/$ARCH"
  ARCHIVE_ARCH="${ARCHIVE%.a}-$ARCH.a"
  cmake -S "$SRC" -B "$ARCH_BUILD" -G Xcode -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$SDKROOT" -DCMAKE_OSX_ARCHITECTURES="$ARCH" -DCMAKE_OSX_DEPLOYMENT_TARGET="$IPHONEOS_DEPLOYMENT_TARGET" -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_APP=OFF -DLLAMA_BUILD_COMMON=OFF -DGGML_NATIVE=OFF -DGGML_METAL=ON -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DBUILD_SHARED_LIBS=OFF
  cmake --build "$ARCH_BUILD" --config Release --target llama
  LIB_COUNT=$(find "$ARCH_BUILD" \( -name 'libllama.a' -o -name 'libggml*.a' \) | wc -l | tr -d ' ')
  test "$LIB_COUNT" -ge 2
  find "$ARCH_BUILD" \( -name 'libllama.a' -o -name 'libggml*.a' \) -print0 | xargs -0 xcrun libtool -static -o "$ARCHIVE_ARCH"
  ARCHIVES="$ARCHIVES $ARCHIVE_ARCH"
done
xcrun lipo -create $ARCHIVES -output "$ARCHIVE"
for symbol in llama_backend_init llama_model_default_params llama_model_load_from_file llama_version; do
  xcrun nm -gU "$ARCHIVE" | grep -q "_$symbol$"
done
    SCRIPT
  }
end
