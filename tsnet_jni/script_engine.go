package main

/*
#include <stdlib.h>
*/
import "C"
import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/dop251/goja"
)

type scriptExecEntry struct {
	vm     *goja.Runtime
	cancel context.CancelFunc
	reason string
}

var (
	scriptMu      sync.Mutex
	activeScripts = make(map[string]*scriptExecEntry)
	scriptClient  = &http.Client{Timeout: 65 * time.Second}
)

//export tsnetInterruptScript
func tsnetInterruptScript(cRunId, cReason *C.char) {
	runId := C.GoString(cRunId)
	reason := C.GoString(cReason)
	if reason == "" {
		reason = "stopped_by_user"
	}
	scriptMu.Lock()
	entry := activeScripts[runId]
	if entry != nil {
		entry.reason = reason
		entry.cancel()
		entry.vm.Interrupt(reason)
	}
	scriptMu.Unlock()
}

//export tsnetRunScript
func tsnetRunScript(
	cRunId, cCode *C.char,
	timeoutMs C.longlong,
	cRpcUrl, cInternalToken, cInitialVarsJson, cEnvJson *C.char,
) *C.char {
	start := time.Now()
	runId := C.GoString(cRunId)
	code := C.GoString(cCode)
	rpcUrl := C.GoString(cRpcUrl)
	internalToken := C.GoString(cInternalToken)
	initialVarsRaw := C.GoString(cInitialVarsJson)
	envRaw := C.GoString(cEnvJson)

	tmoMs := int64(timeoutMs)
	if tmoMs > 0 && tmoMs < 5000 {
		tmoMs = 5000
	}

	varsMap := make(map[string]any)
	varsMissing := make(map[string]bool)
	if initialVarsRaw != "" && initialVarsRaw != "{}" {
		_ = json.Unmarshal([]byte(initialVarsRaw), &varsMap)
	}
	varsPatch := make(map[string]any)
	varRpcUrl := ""
	if strings.HasSuffix(rpcUrl, "/internal/script/call") {
		varRpcUrl = strings.TrimSuffix(rpcUrl, "/internal/script/call") + "/internal/script/var"
	}

	envMap := make(map[string]any)
	if envRaw != "" {
		_ = json.Unmarshal([]byte(envRaw), &envMap)
	}

	ctx, cancel := context.WithCancel(context.Background())
	vm := goja.New()

	entry := &scriptExecEntry{vm: vm, cancel: cancel}
	scriptMu.Lock()
	activeScripts[runId] = entry
	scriptMu.Unlock()

	defer func() {
		cancel()
		scriptMu.Lock()
		delete(activeScripts, runId)
		scriptMu.Unlock()
	}()

	if tmoMs > 0 {
		timer := time.AfterFunc(time.Duration(tmoMs)*time.Millisecond, func() {
			scriptMu.Lock()
			entry.reason = "timeout"
			scriptMu.Unlock()
			cancel()
			vm.Interrupt("timeout")
		})
		defer timer.Stop()
	}

	var logsMu sync.Mutex
	logs := make([]string, 0, 16)
	appendLog := func(line string) {
		logsMu.Lock()
		defer logsMu.Unlock()
		if len(logs) >= 200 {
			return
		}
		if len(line) > 500 {
			line = line[:500] + "..."
		}
		logs = append(logs, line)
	}

	_ = vm.Set("env", envMap)

	_ = vm.Set("nowMs", func(goja.FunctionCall) goja.Value {
		return vm.ToValue(time.Now().UnixMilli())
	})

	_ = vm.Set("log", func(call goja.FunctionCall) goja.Value {
		parts := make([]string, 0, len(call.Arguments))
		for _, a := range call.Arguments {
			if a == nil || goja.IsUndefined(a) {
				parts = append(parts, "undefined")
			} else if goja.IsNull(a) {
				parts = append(parts, "null")
			} else {
				exported := a.Export()
				switch v := exported.(type) {
				case string:
					parts = append(parts, v)
				default:
					if b, err := json.Marshal(v); err == nil {
						parts = append(parts, string(b))
					} else {
						parts = append(parts, fmt.Sprintf("%v", v))
					}
				}
			}
		}
		appendLog(strings.Join(parts, " "))
		return goja.Undefined()
	})

	_ = vm.Set("sleep", func(call goja.FunctionCall) goja.Value {
		ms := int64(0)
		if len(call.Arguments) > 0 && !goja.IsUndefined(call.Arguments[0]) {
			ms = call.Arguments[0].ToInteger()
		}
		if ms <= 0 {
			return goja.Undefined()
		}
		if tmoMs > 0 && ms > tmoMs {
			ms = tmoMs
		}
		select {
		case <-ctx.Done():
			scriptMu.Lock()
			r := entry.reason
			scriptMu.Unlock()
			if r == "" {
				r = "stopped_by_user"
			}
			vm.Interrupt(r)
			return goja.Undefined()
		case <-time.After(time.Duration(ms) * time.Millisecond):
			return goja.Undefined()
		}
	})

	callVarRpc := func(payloadObj map[string]any) (map[string]any, error) {
		if varRpcUrl == "" {
			return nil, fmt.Errorf("var_rpc_unavailable")
		}
		payload, err := json.Marshal(payloadObj)
		if err != nil {
			return nil, err
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, varRpcUrl, bytes.NewReader(payload))
		if err != nil {
			return nil, err
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Internal-Script-Token", internalToken)
		resp, err := scriptClient.Do(req)
		if err != nil {
			return nil, err
		}
		defer resp.Body.Close()
		rawBody, err := io.ReadAll(io.LimitReader(resp.Body, 32*1024*1024))
		if err != nil {
			return nil, err
		}
		var outMap map[string]any
		if err := json.Unmarshal(rawBody, &outMap); err != nil {
			return nil, err
		}
		return outMap, nil
	}

	_ = vm.Set("getVar", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return goja.Undefined()
		}
		key := call.Arguments[0].String()
		if val, ok := varsMap[key]; ok {
			return vm.ToValue(val)
		}
		if !varsMissing[key] && varRpcUrl != "" {
			if res, err := callVarRpc(map[string]any{"op": "get", "key": key}); err == nil {
				if found, _ := res["found"].(bool); found {
					val := res["value"]
					varsMap[key] = val
					return vm.ToValue(val)
				}
				varsMissing[key] = true
			}
		}
		if len(call.Arguments) > 1 {
			return call.Arguments[1]
		}
		return goja.Undefined()
	})

	_ = vm.Set("setVar", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) < 2 {
			return goja.Undefined()
		}
		key := call.Arguments[0].String()
		val := call.Arguments[1].Export()
		varsMap[key] = val
		delete(varsMissing, key)
		if res, err := callVarRpc(map[string]any{"op": "set", "key": key, "value": val}); err == nil {
			if ok, _ := res["ok"].(bool); ok {
				delete(varsPatch, key)
				return vm.ToValue(true)
			}
		}
		varsPatch[key] = val
		return vm.ToValue(true)
	})

	_ = vm.Set("delVar", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return goja.Undefined()
		}
		key := call.Arguments[0].String()
		delete(varsMap, key)
		varsMissing[key] = true
		if res, err := callVarRpc(map[string]any{"op": "del", "key": key}); err == nil {
			if ok, _ := res["ok"].(bool); ok {
				delete(varsPatch, key)
				return vm.ToValue(true)
			}
		}
		varsPatch[key] = nil
		return vm.ToValue(true)
	})

	_ = vm.Set("listVars", func(call goja.FunctionCall) goja.Value {
		query := ""
		if len(call.Arguments) > 0 && !goja.IsUndefined(call.Arguments[0]) && !goja.IsNull(call.Arguments[0]) {
			query = call.Arguments[0].String()
		}
		if res, err := callVarRpc(map[string]any{"op": "keys", "query": query}); err == nil {
			if keys, ok := res["keys"].([]any); ok {
				return vm.ToValue(keys)
			}
		}
		keys := make([]string, 0, len(varsMap))
		for k := range varsMap {
			keys = append(keys, k)
		}
		return vm.ToValue(keys)
	})

	invokeTool := func(toolName string, argsObj map[string]any) map[string]any {
		if ctx.Err() != nil {
			scriptMu.Lock()
			r := entry.reason
			scriptMu.Unlock()
			if r == "" {
				r = "stopped_by_user"
			}
			vm.Interrupt(r)
			return map[string]any{"ok": false, "isError": true, "error": r}
		}
		payload, _ := json.Marshal(map[string]any{
			"tool": toolName,
			"args": argsObj,
		})
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, rpcUrl, bytes.NewReader(payload))
		if err != nil {
			return map[string]any{"ok": false, "isError": true, "error": err.Error()}
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("X-Internal-Script-Token", internalToken)

		resp, err := scriptClient.Do(req)
		if err != nil {
			return map[string]any{"ok": false, "isError": true, "error": err.Error()}
		}
		defer resp.Body.Close()
		rawBody, _ := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024))
		var outMap map[string]any
		if err := json.Unmarshal(rawBody, &outMap); err != nil {
			return map[string]any{
				"ok":      resp.StatusCode >= 200 && resp.StatusCode < 300,
				"isError": resp.StatusCode >= 400,
				"text":    string(rawBody),
			}
		}
		return outMap
	}

	_ = vm.Set("call", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			panic(vm.NewTypeError("call(toolName, args?) requires toolName"))
		}
		toolName := call.Arguments[0].String()
		argsObj := map[string]any{}
		if len(call.Arguments) > 1 && !goja.IsUndefined(call.Arguments[1]) && !goja.IsNull(call.Arguments[1]) {
			if m, ok := call.Arguments[1].Export().(map[string]any); ok {
				argsObj = m
			}
		}
		res := invokeTool(toolName, argsObj)
		return vm.ToValue(res)
	})

	subroutineDepth := 0
	_ = vm.Set("runRoutine", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			panic(vm.NewTypeError("runRoutine(idOrName, args?) requires routine id or name"))
		}
		if subroutineDepth >= 8 {
			panic(vm.NewTypeError("subroutine_max_depth_exceeded (max 8)"))
		}
		idOrName := strings.TrimSpace(call.Arguments[0].String())
		if idOrName == "" {
			panic(vm.NewTypeError("runRoutine: idOrName is empty"))
		}
		subArgs := map[string]any{}
		if len(call.Arguments) > 1 && !goja.IsUndefined(call.Arguments[1]) && !goja.IsNull(call.Arguments[1]) {
			if m, ok := call.Arguments[1].Export().(map[string]any); ok {
				subArgs = m
			}
		}
		fetched := invokeTool("__subroutine_fetch__", map[string]any{"id": idOrName})
		okVal, _ := fetched["ok"].(bool)
		if !okVal {
			errMsg, _ := fetched["error"].(string)
			if errMsg == "" {
				errMsg = "routine_not_found: " + idOrName
			}
			panic(vm.NewTypeError(errMsg))
		}
		subCode, _ := fetched["code"].(string)
		prevArgs := envMap["args"]
		envMap["args"] = subArgs
		subroutineDepth++
		defer func() {
			subroutineDepth--
			envMap["args"] = prevArgs
		}()
		val, err := vm.RunString("(function(){\n" + subCode + "\n})()")
		if err != nil {
			panic(err)
		}
		return val
	})

	_ = vm.Set("waitForText", func(call goja.FunctionCall) goja.Value {
		if len(call.Arguments) == 0 {
			return vm.ToValue(map[string]any{"ok": false, "error": "text is required"})
		}
		txt := call.Arguments[0].String()
		waitMs := int64(5000)
		if len(call.Arguments) > 1 && !goja.IsUndefined(call.Arguments[1]) {
			waitMs = call.Arguments[1].ToInteger()
		}
		res := invokeTool("a11y_wait_for_node", map[string]any{
			"text":       txt,
			"timeout_ms": waitMs,
		})
		return vm.ToValue(res)
	})

	wrapped := "(function(){\n" + code + "\n})();"
	val, runErr := vm.RunString(wrapped)

	out := map[string]any{
		"logs":        logs,
		"vars_patch":  varsPatch,
		"duration_ms": time.Since(start).Milliseconds(),
	}
	if runErr != nil {
		errMsg := runErr.Error()
		scriptMu.Lock()
		r := entry.reason
		scriptMu.Unlock()
		if r != "" {
			errMsg = r
		}
		out["ok"] = false
		out["error"] = errMsg
	} else {
		out["ok"] = true
		out["error"] = ""
		if val != nil && !goja.IsUndefined(val) && !goja.IsNull(val) {
			out["return_value"] = val.Export()
		}
	}
	b, _ := json.Marshal(out)
	return C.CString(string(b))
}
