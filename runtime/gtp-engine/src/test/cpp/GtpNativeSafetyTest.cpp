#include "../../main/cpp/Hook/GtpCallbackGate.h"
#include "../../main/cpp/Hook/GtpElfBuildIdParser.h"
#include "../../main/cpp/Hook/GtpLibraryIdentity.h"

#include <array>
#include <cassert>
#include <cstdlib>
#include <fcntl.h>
#include <future>
#include <limits>
#include <string>
#include <sys/mman.h>
#include <sys/wait.h>
#include <thread>

namespace {
void put64(unsigned char* bytes, uint64_t value) {
  for (size_t i = 0; i < 8; ++i) bytes[i] = static_cast<unsigned char>(value >> (i * 8));
}
std::array<unsigned char, 140> elf() {
  std::array<unsigned char, 140> bytes{};
  std::memcpy(bytes.data(), "\177ELF", 4);
  bytes[4] = 2; bytes[5] = 1; bytes[6] = 1; bytes[16] = 3; bytes[18] = 183;
  bytes[32] = 64; bytes[54] = 56; bytes[56] = 1;
  bytes[64] = 4; bytes[72] = 120; bytes[96] = 20;
  bytes[120] = 4; bytes[124] = 4; bytes[128] = 3;
  std::memcpy(bytes.data() + 132, "GNU\0", 4);
  bytes[136] = 1; bytes[137] = 0x23; bytes[138] = 0xab; bytes[139] = 0xff;
  return bytes;
}
void build_id_boundaries() {
  const auto original = elf();
  char out[129]{};
  assert(gtp_elf::file_build_id(original.data(), original.size(), out));
  assert(std::strcmp(out, "0123abff") == 0);
  for (size_t size = 0; size < original.size(); ++size) {
    assert(!gtp_elf::file_build_id(original.data(), size, out));
  }
  std::array<unsigned char, 141> unaligned{};
  std::memcpy(unaligned.data() + 1, original.data(), original.size());
  assert(gtp_elf::file_build_id(unaligned.data() + 1, original.size(), out));
  auto changed = original;
  put64(changed.data() + 32, std::numeric_limits<uint64_t>::max() - 12);
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
  changed = original;
  put64(changed.data() + 72, std::numeric_limits<uint64_t>::max() - 12);
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
  changed = original;
  put64(changed.data() + 96, std::numeric_limits<uint64_t>::max());
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
  changed = original;
  changed[135] = 'X';
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
  changed = original;
  std::memset(changed.data() + 120, 0xff, 4);
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
  changed = original;
  changed[18] = 62;
  assert(!gtp_elf::file_build_id(changed.data(), changed.size(), out));
}

struct Files {
  char directory[64] = "/tmp/gtp-native-safety-XXXXXX";
  std::string first, other, alias, retired;
  Files() {
    assert(mkdtemp(directory));
    first = std::string(directory) + "/base.apk";
    other = std::string(directory) + "/split.apk";
    alias = std::string(directory) + "/alias.apk";
    retired = std::string(directory) + "/retired.apk";
  }
  ~Files() {
    unlink(first.c_str()); unlink(other.c_str()); unlink(alias.c_str()); unlink(retired.c_str());
    rmdir(directory);
  }
  static int create(const std::string& path) {
    int fd = open(path.c_str(), O_RDWR | O_CREAT | O_EXCL | O_CLOEXEC, 0600);
    assert(fd >= 0);
    assert(ftruncate(fd, 4096) == 0);
    return fd;
  }
};

void library_identity() {
  Files files;
  int fd = Files::create(files.first);
  close(Files::create(files.other));
  assert(symlink(files.first.c_str(), files.alias.c_str()) == 0);
  const std::string entry = "!/lib/arm64-v8a/libil2cpp.so";
  gtp_library::Identity approved, alias, different, invalid;
  int error = 0;
  assert(gtp_library::identify((files.first + entry).c_str(), approved, error));
  assert(gtp_library::identify((files.alias + entry).c_str(), alias, error));
  assert(gtp_library::same(approved, alias));
  assert(gtp_library::identify((files.other + entry).c_str(), different, error));
  assert(!gtp_library::same(approved, different));
  assert(gtp_library::identify((files.first + "!/lib/x86_64/libil2cpp.so").c_str(), different, error));
  assert(!gtp_library::same(approved, different));
  assert(!gtp_library::identify((files.first + "!/").c_str(), invalid, error));
  assert(error == EINVAL && !gtp_library::same(approved, invalid));
  assert(!gtp_library::identify("libil2cpp.so", invalid, error));
  assert(!gtp_library::identify((files.retired + entry).c_str(), invalid, error));
  assert(error == ENOENT && !gtp_library::same(invalid, invalid));
  assert(!gtp_library::identify(files.directory, invalid, error));
  assert(error == EINVAL);

  void* mapping = mmap(nullptr, 4096, PROT_READ, MAP_PRIVATE, fd, 0);
  assert(mapping != MAP_FAILED);
  assert(gtp_library::maps_to(mapping, approved, error));
  assert(rename(files.first.c_str(), files.retired.c_str()) == 0);
  close(Files::create(files.first));
  assert(gtp_library::identify((files.first + entry).c_str(), different, error));
  assert(!gtp_library::same(approved, different));
  assert(!gtp_library::maps_to(mapping, different, error));
  assert(gtp_library::maps_to(mapping, approved, error));

  pid_t child = fork();
  assert(child >= 0);
  if (child == 0) _exit(gtp_library::same(approved, approved) ? 1 : 0);
  int status = 0;
  assert(waitpid(child, &status, 0) == child && WIFEXITED(status) && WEXITSTATUS(status) == 0);
  assert(munmap(mapping, 4096) == 0);
  close(fd);
}

void callback_quiescence() {
  gtp_hooks::CallbackGate gate;
  gate.start();
  std::promise<void> entered, release;
  std::shared_future<void> may_leave = release.get_future().share();
  std::atomic<bool> stopped{false};
  std::thread reader([&] {
    gtp_hooks::CallbackGate::Scope outer(gate), nested(gate);
    assert(outer && nested);
    entered.set_value();
    may_leave.wait();
  });
  entered.get_future().wait();
  std::thread stopper([&] { gate.stop(); stopped.store(true); });
  while (gate.active()) std::this_thread::yield();
  {
    gtp_hooks::CallbackGate::Scope late(gate);
    assert(!late && !stopped.load());
  }
  release.set_value();
  reader.join(); stopper.join();
  assert(stopped.load());
  gate.start();
  {
    gtp_hooks::CallbackGate::Scope restarted(gate);
    assert(restarted);
  }
  pid_t child = fork();
  assert(child >= 0);
  if (child == 0) {
    gtp_hooks::CallbackGate::Scope inherited(gate);
    _exit(inherited ? 1 : 0);
  }
  int status = 0;
  assert(waitpid(child, &status, 0) == child && WIFEXITED(status) && WEXITSTATUS(status) == 0);
  gate.stop();
}
} // namespace

int main() {
  build_id_boundaries();
  library_identity();
  callback_quiescence();
}
