#define CL_TARGET_OPENCL_VERSION 300
#include <CL/cl.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stddef.h>

/*
 * Dynamic dlopen stub for libOpenCL.so on Android.
 *
 * Keeps libOpenCL.so OUT of DT_NEEDED so libllama_jni.so loads cleanly even on
 * devices without a public OpenCL vendor library. On devices with OpenCL
 * (e.g. Snapdragon/Adreno, Mali with uses-native-library), all calls are
 * forwarded directly to the real driver library.
 */

static pthread_once_t g_ocl_once = PTHREAD_ONCE_INIT;
static void * g_ocl_lib = NULL;

static void ocl_init_once(void) {
    static const char * kCandidates[] = {
        "libOpenCL.so",
        "/vendor/lib64/libOpenCL.so",
        "/system/vendor/lib64/libOpenCL.so",
        "libOpenCL.so.1",
        NULL
    };
    for (int i = 0; kCandidates[i] != NULL; ++i) {
        g_ocl_lib = dlopen(kCandidates[i], RTLD_LAZY | RTLD_LOCAL);
        if (g_ocl_lib != NULL) {
            break;
        }
    }
}

static void * ocl_sym(const char * name) {
    pthread_once(&g_ocl_once, ocl_init_once);
    if (!g_ocl_lib) {
        return NULL;
    }
    return dlsym(g_ocl_lib, name);
}

#define OCL_DECL(name) static name##_fn fn = NULL; if (!fn) fn = (name##_fn) ocl_sym(#name)

typedef cl_int (CL_API_CALL *clGetPlatformIDs_fn)(cl_uint, cl_platform_id *, cl_uint *);
typedef cl_int (CL_API_CALL *clGetPlatformInfo_fn)(cl_platform_id, cl_platform_info, size_t, void *, size_t *);
typedef cl_int (CL_API_CALL *clGetDeviceIDs_fn)(cl_platform_id, cl_device_type, cl_uint, cl_device_id *, cl_uint *);
typedef cl_int (CL_API_CALL *clGetDeviceInfo_fn)(cl_device_id, cl_device_info, size_t, void *, size_t *);
typedef cl_context (CL_API_CALL *clCreateContext_fn)(const cl_context_properties *, cl_uint, const cl_device_id *, void (CL_CALLBACK *)(const char *, const void *, size_t, void *), void *, cl_int *);
typedef cl_command_queue (CL_API_CALL *clCreateCommandQueue_fn)(cl_context, cl_device_id, cl_command_queue_properties, cl_int *);
typedef cl_mem (CL_API_CALL *clCreateBuffer_fn)(cl_context, cl_mem_flags, size_t, void *, cl_int *);
typedef cl_mem (CL_API_CALL *clCreateBufferWithProperties_fn)(cl_context, const cl_mem_properties *, cl_mem_flags, size_t, void *, cl_int *);
typedef cl_mem (CL_API_CALL *clCreateSubBuffer_fn)(cl_mem, cl_mem_flags, cl_buffer_create_type, const void *, cl_int *);
typedef cl_mem (CL_API_CALL *clCreateImage_fn)(cl_context, cl_mem_flags, const cl_image_format *, const cl_image_desc *, void *, cl_int *);
typedef cl_int (CL_API_CALL *clReleaseMemObject_fn)(cl_mem);
typedef cl_program (CL_API_CALL *clCreateProgramWithSource_fn)(cl_context, cl_uint, const char **, const size_t *, cl_int *);
typedef cl_program (CL_API_CALL *clCreateProgramWithBinary_fn)(cl_context, cl_uint, const cl_device_id *, const size_t *, const unsigned char **, cl_int *, cl_int *);
typedef cl_int (CL_API_CALL *clBuildProgram_fn)(cl_program, cl_uint, const cl_device_id *, const char *, void (CL_CALLBACK *)(cl_program, void *), void *);
typedef cl_int (CL_API_CALL *clGetProgramInfo_fn)(cl_program, cl_program_info, size_t, void *, size_t *);
typedef cl_int (CL_API_CALL *clGetProgramBuildInfo_fn)(cl_program, cl_device_id, cl_program_build_info, size_t, void *, size_t *);
typedef cl_int (CL_API_CALL *clReleaseProgram_fn)(cl_program);
typedef cl_kernel (CL_API_CALL *clCreateKernel_fn)(cl_program, const char *, cl_int *);
typedef cl_int (CL_API_CALL *clReleaseKernel_fn)(cl_kernel);
typedef cl_int (CL_API_CALL *clSetKernelArg_fn)(cl_kernel, cl_uint, size_t, const void *);
typedef cl_int (CL_API_CALL *clGetKernelWorkGroupInfo_fn)(cl_kernel, cl_device_id, cl_kernel_work_group_info, size_t, void *, size_t *);
typedef cl_int (CL_API_CALL *clGetKernelSubGroupInfo_fn)(cl_kernel, cl_device_id, cl_kernel_sub_group_info, size_t, const void *, size_t, void *, size_t *);
typedef cl_int (CL_API_CALL *clWaitForEvents_fn)(cl_uint, const cl_event *);
typedef cl_int (CL_API_CALL *clReleaseEvent_fn)(cl_event);
typedef cl_int (CL_API_CALL *clFlush_fn)(cl_command_queue);
typedef cl_int (CL_API_CALL *clFinish_fn)(cl_command_queue);
typedef cl_int (CL_API_CALL *clEnqueueReadBuffer_fn)(cl_command_queue, cl_mem, cl_bool, size_t, size_t, void *, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueWriteBuffer_fn)(cl_command_queue, cl_mem, cl_bool, size_t, size_t, const void *, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueFillBuffer_fn)(cl_command_queue, cl_mem, const void *, size_t, size_t, size_t, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueCopyBuffer_fn)(cl_command_queue, cl_mem, cl_mem, size_t, size_t, size_t, cl_uint, const cl_event *, cl_event *);
typedef void * (CL_API_CALL *clEnqueueMapBuffer_fn)(cl_command_queue, cl_mem, cl_bool, cl_map_flags, size_t, size_t, cl_uint, const cl_event *, cl_event *, cl_int *);
typedef cl_int (CL_API_CALL *clEnqueueUnmapMemObject_fn)(cl_command_queue, cl_mem, void *, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueNDRangeKernel_fn)(cl_command_queue, cl_kernel, cl_uint, const size_t *, const size_t *, const size_t *, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueMarkerWithWaitList_fn)(cl_command_queue, cl_uint, const cl_event *, cl_event *);
typedef cl_int (CL_API_CALL *clEnqueueBarrierWithWaitList_fn)(cl_command_queue, cl_uint, const cl_event *, cl_event *);

CL_API_ENTRY cl_int CL_API_CALL clGetPlatformIDs(cl_uint n, cl_platform_id * p, cl_uint * np) {
    OCL_DECL(clGetPlatformIDs);
    if (!fn) { if (np) *np = 0; return -1001; /* CL_PLATFORM_NOT_FOUND_KHR */ }
    return fn(n, p, np);
}

CL_API_ENTRY cl_int CL_API_CALL clGetPlatformInfo(cl_platform_id p, cl_platform_info k, size_t s, void * v, size_t * r) {
    OCL_DECL(clGetPlatformInfo);
    return fn ? fn(p, k, s, v, r) : CL_INVALID_PLATFORM;
}

CL_API_ENTRY cl_int CL_API_CALL clGetDeviceIDs(cl_platform_id p, cl_device_type t, cl_uint n, cl_device_id * d, cl_uint * nd) {
    OCL_DECL(clGetDeviceIDs);
    if (!fn) { if (nd) *nd = 0; return CL_DEVICE_NOT_FOUND; }
    return fn(p, t, n, d, nd);
}

CL_API_ENTRY cl_int CL_API_CALL clGetDeviceInfo(cl_device_id d, cl_device_info k, size_t s, void * v, size_t * r) {
    OCL_DECL(clGetDeviceInfo);
    return fn ? fn(d, k, s, v, r) : CL_INVALID_DEVICE;
}

CL_API_ENTRY cl_context CL_API_CALL clCreateContext(const cl_context_properties * props, cl_uint n, const cl_device_id * d, void (CL_CALLBACK *cb)(const char *, const void *, size_t, void *), void * u, cl_int * err) {
    OCL_DECL(clCreateContext);
    if (!fn) { if (err) *err = CL_INVALID_PLATFORM; return NULL; }
    return fn(props, n, d, cb, u, err);
}

CL_API_ENTRY cl_command_queue CL_API_CALL clCreateCommandQueue(cl_context c, cl_device_id d, cl_command_queue_properties p, cl_int * err) {
    OCL_DECL(clCreateCommandQueue);
    if (!fn) { if (err) *err = CL_INVALID_CONTEXT; return NULL; }
    return fn(c, d, p, err);
}

CL_API_ENTRY cl_mem CL_API_CALL clCreateBuffer(cl_context c, cl_mem_flags f, size_t s, void * h, cl_int * err) {
    OCL_DECL(clCreateBuffer);
    if (!fn) { if (err) *err = CL_INVALID_CONTEXT; return NULL; }
    return fn(c, f, s, h, err);
}

CL_API_ENTRY cl_mem CL_API_CALL clCreateBufferWithProperties(cl_context c, const cl_mem_properties * props, cl_mem_flags f, size_t s, void * h, cl_int * err) {
    OCL_DECL(clCreateBufferWithProperties);
    if (fn) return fn(c, props, f, s, h, err);
    return clCreateBuffer(c, f, s, h, err);
}

CL_API_ENTRY cl_mem CL_API_CALL clCreateSubBuffer(cl_mem m, cl_mem_flags f, cl_buffer_create_type t, const void * info, cl_int * err) {
    OCL_DECL(clCreateSubBuffer);
    if (!fn) { if (err) *err = CL_INVALID_MEM_OBJECT; return NULL; }
    return fn(m, f, t, info, err);
}

CL_API_ENTRY cl_mem CL_API_CALL clCreateImage(cl_context c, cl_mem_flags f, const cl_image_format * fmt, const cl_image_desc * desc, void * h, cl_int * err) {
    OCL_DECL(clCreateImage);
    if (!fn) { if (err) *err = CL_INVALID_CONTEXT; return NULL; }
    return fn(c, f, fmt, desc, h, err);
}

CL_API_ENTRY cl_int CL_API_CALL clReleaseMemObject(cl_mem m) {
    OCL_DECL(clReleaseMemObject);
    return fn ? fn(m) : CL_INVALID_MEM_OBJECT;
}

CL_API_ENTRY cl_program CL_API_CALL clCreateProgramWithSource(cl_context c, cl_uint n, const char ** s, const size_t * l, cl_int * err) {
    OCL_DECL(clCreateProgramWithSource);
    if (!fn) { if (err) *err = CL_INVALID_CONTEXT; return NULL; }
    return fn(c, n, s, l, err);
}

CL_API_ENTRY cl_program CL_API_CALL clCreateProgramWithBinary(cl_context c, cl_uint n, const cl_device_id * d, const size_t * l, const unsigned char ** b, cl_int * bs, cl_int * err) {
    OCL_DECL(clCreateProgramWithBinary);
    if (!fn) { if (err) *err = CL_INVALID_CONTEXT; return NULL; }
    return fn(c, n, d, l, b, bs, err);
}

CL_API_ENTRY cl_int CL_API_CALL clBuildProgram(cl_program p, cl_uint n, const cl_device_id * d, const char * opts, void (CL_CALLBACK *cb)(cl_program, void *), void * u) {
    OCL_DECL(clBuildProgram);
    return fn ? fn(p, n, d, opts, cb, u) : CL_INVALID_PROGRAM;
}

CL_API_ENTRY cl_int CL_API_CALL clGetProgramInfo(cl_program p, cl_program_info k, size_t s, void * v, size_t * r) {
    OCL_DECL(clGetProgramInfo);
    return fn ? fn(p, k, s, v, r) : CL_INVALID_PROGRAM;
}

CL_API_ENTRY cl_int CL_API_CALL clGetProgramBuildInfo(cl_program p, cl_device_id d, cl_program_build_info k, size_t s, void * v, size_t * r) {
    OCL_DECL(clGetProgramBuildInfo);
    return fn ? fn(p, d, k, s, v, r) : CL_INVALID_PROGRAM;
}

CL_API_ENTRY cl_int CL_API_CALL clReleaseProgram(cl_program p) {
    OCL_DECL(clReleaseProgram);
    return fn ? fn(p) : CL_INVALID_PROGRAM;
}

CL_API_ENTRY cl_kernel CL_API_CALL clCreateKernel(cl_program p, const char * name, cl_int * err) {
    OCL_DECL(clCreateKernel);
    if (!fn) { if (err) *err = CL_INVALID_PROGRAM; return NULL; }
    return fn(p, name, err);
}

CL_API_ENTRY cl_int CL_API_CALL clReleaseKernel(cl_kernel k) {
    OCL_DECL(clReleaseKernel);
    return fn ? fn(k) : CL_INVALID_KERNEL;
}

CL_API_ENTRY cl_int CL_API_CALL clSetKernelArg(cl_kernel k, cl_uint i, size_t s, const void * v) {
    OCL_DECL(clSetKernelArg);
    return fn ? fn(k, i, s, v) : CL_INVALID_KERNEL;
}

CL_API_ENTRY cl_int CL_API_CALL clGetKernelWorkGroupInfo(cl_kernel k, cl_device_id d, cl_kernel_work_group_info p, size_t s, void * v, size_t * r) {
    OCL_DECL(clGetKernelWorkGroupInfo);
    return fn ? fn(k, d, p, s, v, r) : CL_INVALID_KERNEL;
}

CL_API_ENTRY cl_int CL_API_CALL clGetKernelSubGroupInfo(cl_kernel k, cl_device_id d, cl_kernel_sub_group_info p, size_t is, const void * iv, size_t os, void * ov, size_t * r) {
    OCL_DECL(clGetKernelSubGroupInfo);
    return fn ? fn(k, d, p, is, iv, os, ov, r) : CL_INVALID_OPERATION;
}

CL_API_ENTRY cl_int CL_API_CALL clWaitForEvents(cl_uint n, const cl_event * e) {
    OCL_DECL(clWaitForEvents);
    return fn ? fn(n, e) : CL_INVALID_EVENT;
}

CL_API_ENTRY cl_int CL_API_CALL clReleaseEvent(cl_event e) {
    OCL_DECL(clReleaseEvent);
    return fn ? fn(e) : CL_INVALID_EVENT;
}

CL_API_ENTRY cl_int CL_API_CALL clFlush(cl_command_queue q) {
    OCL_DECL(clFlush);
    return fn ? fn(q) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clFinish(cl_command_queue q) {
    OCL_DECL(clFinish);
    return fn ? fn(q) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueReadBuffer(cl_command_queue q, cl_mem m, cl_bool b, size_t o, size_t s, void * p, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueReadBuffer);
    return fn ? fn(q, m, b, o, s, p, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueWriteBuffer(cl_command_queue q, cl_mem m, cl_bool b, size_t o, size_t s, const void * p, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueWriteBuffer);
    return fn ? fn(q, m, b, o, s, p, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueFillBuffer(cl_command_queue q, cl_mem m, const void * pat, size_t ps, size_t o, size_t s, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueFillBuffer);
    return fn ? fn(q, m, pat, ps, o, s, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueCopyBuffer(cl_command_queue q, cl_mem src, cl_mem dst, size_t so, size_t do_, size_t s, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueCopyBuffer);
    return fn ? fn(q, src, dst, so, do_, s, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY void * CL_API_CALL clEnqueueMapBuffer(cl_command_queue q, cl_mem m, cl_bool b, cl_map_flags f, size_t o, size_t s, cl_uint nw, const cl_event * w, cl_event * e, cl_int * err) {
    OCL_DECL(clEnqueueMapBuffer);
    if (!fn) { if (err) *err = CL_INVALID_COMMAND_QUEUE; return NULL; }
    return fn(q, m, b, f, o, s, nw, w, e, err);
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueUnmapMemObject(cl_command_queue q, cl_mem m, void * p, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueUnmapMemObject);
    return fn ? fn(q, m, p, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueNDRangeKernel(cl_command_queue q, cl_kernel k, cl_uint wd, const size_t * go, const size_t * gs, const size_t * ls, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueNDRangeKernel);
    return fn ? fn(q, k, wd, go, gs, ls, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueMarkerWithWaitList(cl_command_queue q, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueMarkerWithWaitList);
    return fn ? fn(q, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}

CL_API_ENTRY cl_int CL_API_CALL clEnqueueBarrierWithWaitList(cl_command_queue q, cl_uint nw, const cl_event * w, cl_event * e) {
    OCL_DECL(clEnqueueBarrierWithWaitList);
    return fn ? fn(q, nw, w, e) : CL_INVALID_COMMAND_QUEUE;
}
