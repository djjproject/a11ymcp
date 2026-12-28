import json, os, shlex, sys

preset_path = sys.argv[1]
preset_name = sys.argv[2] if len(sys.argv) > 2 else "arm64-android-snapdragon-release"
with open(preset_path, "r", encoding="utf-8") as f:
    data = json.load(f)

presets = {p["name"]: p for p in data.get("configurePresets", [])}
def merge(name):
    p = presets.get(name, {})
    out = {}
    inh = p.get("inherits", [])
    if isinstance(inh, str):
        inh = [inh]
    for parent in inh:
        out.update(merge(parent))
    for k, v in p.get("cacheVariables", {}).items():
        if isinstance(v, dict):
            v = v.get("value", "")
        out[k] = str(v)
    return out

vars_map = merge(preset_name)
skip = {
    "CMAKE_TOOLCHAIN_FILE", "ANDROID_ABI", "ANDROID_PLATFORM", "ANDROID_STL",
    "CMAKE_BUILD_TYPE", "GGML_OPENCL", "GGML_VULKAN", "GGML_HEXAGON",
    "BUILD_SHARED_LIBS", "CMAKE_INSTALL_PREFIX", "CMAKE_C_FLAGS", "CMAKE_CXX_FLAGS",
    "OpenCL_INCLUDE_DIR", "OpenCL_LIBRARY", "Vulkan_INCLUDE_DIR", "Vulkan_LIBRARY",
}
args = []
for k, v in vars_map.items():
    if k in skip:
        continue
    v = os.path.expandvars(v.replace("$env{", "${"))
    if "$" in v:
        continue
    args.append(f"-D{k}={v}")
print(" ".join(shlex.quote(a) for a in args))
