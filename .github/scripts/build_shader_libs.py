import glob
import os
import shutil
import subprocess
import sys
import tempfile

CACHE_DIR = "shader_libs_cache"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
SHADERC_SO = "libshaderc.so"
SPVC_SO = "libspirv-cross-c-shared.so"


def is_arm64_elf(path):
    try:
        with open(path, "rb") as f:
            h = f.read(20)
        return len(h) == 20 and h[:4] == b"\x7fELF" and h[4] == 2 and int.from_bytes(h[18:20], "little") == 183
    except OSError:
        return False


def run(cmd, cwd=None):
    print(f"[RUN] {' '.join(cmd)}", flush=True)
    subprocess.run(cmd, cwd=cwd, check=True)


def find_ndk():
    for env_key in ("ANDROID_NDK_LATEST_HOME", "ANDROID_NDK_HOME", "ANDROID_NDK_ROOT"):
        val = os.environ.get(env_key, "")
        if val and os.path.exists(os.path.join(val, "build/cmake/android.toolchain.cmake")):
            return val
    cands = sorted(glob.glob("/usr/local/lib/android/sdk/ndk/*"), reverse=True)
    for c in cands:
        if os.path.exists(os.path.join(c, "build/cmake/android.toolchain.cmake")):
            return c
    raise RuntimeError("Khong tim thay Android NDK tren GitHub Actions runner!")


def find_tool(name):
    found = shutil.which(name)
    if found:
        return found
    cands = sorted(glob.glob(f"/usr/local/lib/android/sdk/cmake/*/bin/{name}"), reverse=True)
    return cands[0] if cands else None


def find_strip(ndk):
    cands = glob.glob(os.path.join(ndk, "toolchains/llvm/prebuilt/*/bin/llvm-strip"))
    return cands[0] if cands else shutil.which("llvm-strip")


def find_built_so(root_dir, target_name):
    for r, _, fs in os.walk(root_dir):
        if target_name in fs:
            return os.path.join(r, target_name)
    for r, _, fs in os.walk(root_dir):
        for fn in fs:
            if fn.startswith(target_name):
                return os.path.join(r, fn)
    raise FileNotFoundError(f"Khong tim thay {target_name} sau khi bien dich!")


def finalize_so(src_path, cache_dst, strip_bin):
    os.makedirs(CACHE_DIR, exist_ok=True)
    real_src = os.path.realpath(src_path)
    shutil.copy2(real_src, cache_dst)
    if strip_bin:
        subprocess.run([strip_bin, "--strip-unneeded", cache_dst], check=False)
    if not is_arm64_elf(cache_dst):
        raise RuntimeError(f"{cache_dst} khong phai tep ARM64 ELF hop le!")
    print(f"[OK] Built {os.path.basename(cache_dst)} ({os.path.getsize(cache_dst) / 1048576:.2f} MB)", flush=True)


def build_shaderc(work, cmake_bin, gen_args, toolchain, jobs, strip_bin):
    src = os.path.join(work, "shaderc")
    bld = os.path.join(work, "shaderc_build")
    run(["git", "clone", "--depth=1", "https://github.com/google/shaderc.git", src])
    run([sys.executable, "utils/git-sync-deps"], cwd=src)
    run([
        cmake_bin, "-S", src, "-B", bld,
        *gen_args,
        f"-DCMAKE_TOOLCHAIN_FILE={toolchain}",
        "-DANDROID_ABI=arm64-v8a",
        "-DANDROID_PLATFORM=android-24",
        "-DANDROID_STL=c++_static",
        "-DCMAKE_BUILD_TYPE=Release",
        "-DBUILD_TESTING=OFF",
        "-DSHADERC_SKIP_TESTS=ON",
        "-DSHADERC_SKIP_EXAMPLES=ON",
        "-DSHADERC_SKIP_COPYRIGHT_CHECK=ON",
        "-DSHADERC_ENABLE_WERROR_COMPILE=OFF",
        "-DSPIRV_SKIP_TESTS=ON",
        "-DSPIRV_SKIP_EXECUTABLES=ON",
        "-DSPIRV_WERROR=OFF",
        "-DENABLE_GLSLANG_BINARIES=OFF",
        "-DENABLE_CTEST=OFF",
    ])
    run([cmake_bin, "--build", bld, "--target", "shaderc_shared", f"-j{jobs}"])
    built = find_built_so(bld, "libshaderc_shared.so")
    finalize_so(built, os.path.join(CACHE_DIR, SHADERC_SO), strip_bin)


def build_spirv_cross(work, cmake_bin, gen_args, toolchain, jobs, strip_bin):
    src = os.path.join(work, "SPIRV-Cross")
    bld = os.path.join(work, "spvc_build")
    run(["git", "clone", "--depth=1", "https://github.com/KhronosGroup/SPIRV-Cross.git", src])
    run([
        cmake_bin, "-S", src, "-B", bld,
        *gen_args,
        f"-DCMAKE_TOOLCHAIN_FILE={toolchain}",
        "-DANDROID_ABI=arm64-v8a",
        "-DANDROID_PLATFORM=android-24",
        "-DANDROID_STL=c++_static",
        "-DCMAKE_BUILD_TYPE=Release",
        "-DSPIRV_CROSS_SHARED=ON",
        "-DSPIRV_CROSS_STATIC=ON",
        "-DSPIRV_CROSS_CLI=OFF",
        "-DSPIRV_CROSS_ENABLE_TESTS=OFF",
        "-DSPIRV_CROSS_ENABLE_C_API=ON",
    ])
    run([cmake_bin, "--build", bld, "--target", "spirv-cross-c-shared", f"-j{jobs}"])
    built = find_built_so(bld, SPVC_SO)
    finalize_so(built, os.path.join(CACHE_DIR, SPVC_SO), strip_bin)


def main():
    os.makedirs(CACHE_DIR, exist_ok=True)
    os.makedirs(JNI_DIR, exist_ok=True)

    c_shaderc = os.path.join(CACHE_DIR, SHADERC_SO)
    c_spvc = os.path.join(CACHE_DIR, SPVC_SO)
    need_shaderc = not is_arm64_elf(c_shaderc)
    need_spvc = not is_arm64_elf(c_spvc)

    if need_shaderc or need_spvc:
        ndk = find_ndk()
        toolchain = os.path.join(ndk, "build/cmake/android.toolchain.cmake")
        cmake_bin = find_tool("cmake")
        if not cmake_bin:
            raise RuntimeError("Khong tim thay cmake!")
        ninja_bin = find_tool("ninja")
        gen_args = ["-G", "Ninja", f"-DCMAKE_MAKE_PROGRAM={ninja_bin}"] if ninja_bin else ["-G", "Unix Makefiles"]
        strip_bin = find_strip(ndk)
        jobs = str(os.cpu_count() or 4)
        print(f"[INFO] NDK={ndk} | cmake={cmake_bin} | ninja={ninja_bin or 'make'} | jobs={jobs}", flush=True)

        with tempfile.TemporaryDirectory() as work:
            if need_shaderc:
                build_shaderc(work, cmake_bin, gen_args, toolchain, jobs, strip_bin)
            if need_spvc:
                build_spirv_cross(work, cmake_bin, gen_args, toolchain, jobs, strip_bin)
    else:
        print("[OK] Restored libshaderc.so & libspirv-cross-c-shared.so from cache!", flush=True)

    for name in (SHADERC_SO, SPVC_SO):
        src = os.path.join(CACHE_DIR, name)
        dst = os.path.join(JNI_DIR, name)
        shutil.copy2(src, dst)
        print(f"[OK] Bundled jniLibs/arm64-v8a/{name} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)


if __name__ == "__main__":
    main()
