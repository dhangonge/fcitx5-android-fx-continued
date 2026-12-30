/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
#pragma once

#include <fcitx/candidatelist.h>
#include <cstdint>
#include <memory>
#include <unordered_map>
#include "../helper-types.h"

namespace fcitx {

// Only accessed on the fcitx thread. No candidate pointers or user text cross
// the JNI boundary as an identity. The list owns all candidate lifetimes.
class CandidateBindings {
    struct Binding {
        uint64_t identity;
        std::string text;
        std::string comment;
        std::string display;
        std::string annotation;
        int64_t token;
    };

    std::weak_ptr<CandidateList> owner_;
    int page_ = -1;
    std::unordered_map<int, Binding> slots_;

    static int pageOf(const CandidateList &list) {
        auto *p = list.toPageable();
        return p ? p->currentPage() : -1;
    }

    template<class Word>
    static uint64_t identity(const Word &word) {
        // The prepared Android core assigns a non-reusable serial. Plain
        // upstream builds have only the object's address within its owner.
        if constexpr (requires { word.androidIdentity(); }) {
            return word.androidIdentity();
        }
        return reinterpret_cast<uintptr_t>(&word);
    }

public:
    void clear() {
        owner_.reset();
        slots_.clear();
    }

    void begin(const std::shared_ptr<CandidateList> &list) {
        const auto page = list ? pageOf(*list) : -1;
        if (!list || list != owner_.lock() || page != page_) {
            slots_.clear();
            owner_ = list;
            page_ = page;
        }
    }

    int64_t bind(int index, bool bulk, const CandidateWord &word, const CandidateEntity &shown) {
        const auto slot = bulk ? ~index : index;
        auto &value = slots_[slot];
        const auto id = identity(word);
        if (value.token == 0 || value.identity != id || value.display != shown.text ||
            value.annotation != shown.comment) {
            static int64_t next = 0;
            const auto serial = ++next;
            value = {id, word.text().toString(), word.comment().toString(),
                     shown.text, shown.comment, bulk ? -serial : serial};
        }
        return value.token;
    }

    const CandidateWord *resolve(const std::shared_ptr<CandidateList> &list,
                                 int index, int64_t token) const {
        if (!token || index < 0 || !list || list != owner_.lock() || pageOf(*list) != page_) {
            return nullptr;
        }
        const bool bulk = token < 0;
        const auto slot = slots_.find(bulk ? ~index : index);
        if (slot == slots_.end() || slot->second.token != token) return nullptr;
        const auto &bound = slot->second;
        try {
            if (bulk ? !list->toBulk() : index >= list->size()) return nullptr;
            const auto &word = bulk ? list->toBulk()->candidateFromAll(index) : list->candidate(index);
            if (identity(word) != bound.identity || word.isPlaceHolder() ||
                word.text().toString() != bound.text || word.comment().toString() != bound.comment) {
                return nullptr;
            }
            return &word;
        } catch (const std::exception &) {
            return nullptr;
        }
    }
};

} // namespace fcitx
