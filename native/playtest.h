#pragma once
#include "custom.h"

// Only the isolated --playtest build includes this file. A new character
// normally has no currency and cannot make the first offline Gem purchase.
// Don't overwrite a non-empty shared Gem wallet inherited from another slot.
static inline void playtest_starter(State *s) {
    if (!get32(s, ADDR_myMoney)) put32(s, ADDR_myMoney, 1000);
    if (!get32(s, ADDR_myGEM)) put32(s, ADDR_myGEM, 1000);
}

// Write the two live balances, not the UI strings. The original save routines
// will persist gold in the character slot and Gems in the shared wallet.
static inline void playtest_refill(State *s) {
    const u32 balance = 9999999;
    put32(s, ADDR_myMoney, balance);
    put32(s, ADDR_myGEM, balance);
}
