package com.techguru.omniboot;

interface IShell {
    void destroy() = 16777114; // Shizuku's fixed transaction id
    String run(String command) = 1;
}
