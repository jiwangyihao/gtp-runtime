#pragma once

#include <atomic>
#include <condition_variable>
#include <mutex>
#include <unistd.h>

namespace gtp_hooks {
// Control operations are serialized by the owner. Callback scopes never wait on
// control locks or allocate, and can nest through managed runtime invocations.
class CallbackGate {
 public:
  class Scope {
   public:
    explicit Scope(CallbackGate& gate) : gate_(gate.enter() ? &gate : nullptr) {}
    ~Scope() { if (gate_) gate_->leave(); }
    Scope(const Scope&) = delete;
    Scope& operator=(const Scope&) = delete;
    explicit operator bool() const { return gate_ != nullptr; }
   private:
    CallbackGate* gate_;
  };

  void start() { process_.store(getpid()); enabled_.store(true, std::memory_order_seq_cst); }
  bool active() const {
    return enabled_.load(std::memory_order_seq_cst) && process_.load() == getpid();
  }
  void stop() {
    if (process_.load() != getpid()) return;
    enabled_.store(false, std::memory_order_seq_cst);
    std::unique_lock<std::mutex> lock(wait_mutex_);
    idle_.wait(lock, [this] { return readers_.load(std::memory_order_seq_cst) == 0; });
  }

 private:
  bool enter() {
    if (!active()) return false;
    readers_.fetch_add(1, std::memory_order_seq_cst);
    if (active()) return true;
    leave();
    return false;
  }
  void leave() {
    if (readers_.fetch_sub(1, std::memory_order_seq_cst) == 1
        && !enabled_.load(std::memory_order_seq_cst)) {
      std::lock_guard<std::mutex> lock(wait_mutex_);
      idle_.notify_all();
    }
  }
  std::atomic<bool> enabled_{false};
  std::atomic<pid_t> process_{0};
  std::atomic<unsigned int> readers_{0};
  std::mutex wait_mutex_;
  std::condition_variable idle_;
};
} // namespace gtp_hooks
