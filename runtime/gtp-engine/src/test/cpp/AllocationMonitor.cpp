// Keep replacement allocation functions outside the test translation unit: the optimizer must
// see real new/delete calls while the hot-path allocation tripwire is armed.
#include <cstddef>
#include <cstdlib>
#include <new>

namespace gtp_test { bool forbid_allocations = false; }

void* operator new(std::size_t size) {
  if (gtp_test::forbid_allocations) std::abort();
  if (void* result = std::malloc(size == 0 ? 1 : size)) return result;
  throw std::bad_alloc();
}
void* operator new[](std::size_t size) { return ::operator new(size); }
void operator delete(void* pointer) noexcept { std::free(pointer); }
void operator delete[](void* pointer) noexcept { std::free(pointer); }
void operator delete(void* pointer, std::size_t) noexcept { std::free(pointer); }
void operator delete[](void* pointer, std::size_t) noexcept { std::free(pointer); }
