#pragma once

#include <gtp/engine_api.h>

namespace gtp_engine_modules {
const gtp_engine_api_v1* api();
// 解析阶段封闭注册；保留 IL2CPP handle，元数据能力随进程存活。
bool prepare(void* handle, const char* path);
// 通用 Hook 全部安装成功且翻译服务启用后调用；失败安装不发布 ready。
void notify_ready();
bool is_composition_key(const uint16_t* text, size_t size);
size_t compose(const uint16_t* text, size_t size, gtp_context_lookup_fn lookup,
               void* lookup_ctx, uint16_t* out, size_t capacity);
const gtp_image_owner_contract* image_owner();
}
