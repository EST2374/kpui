package dev.kpui.editor.web

import dev.kpui.editor.ui.SampleCode

/** The project a visitor finds at the first visit, to try the editor on without a folder of their own. */
internal object SampleProject {
    const val NAME = "sample"

    /** The file that is in front. */
    const val FRONT = "src/Notebook.kt"

    /** Its files, by their paths in it. */
    val files: Map<String, String> = mapOf(
        "README.md" to """
            |# A sample to try the editor on
            |
            |This project is kept in your browser. Change it as you like: nothing is sent anywhere, and it is
            |still here at your next visit.
            |
            |- Shift twice searches everywhere: files, classes, commands.
            |- Ctrl+Shift+F finds in all files, Ctrl+Shift+R replaces in them.
            |- Ctrl+F12 lists what the file declares, Ctrl+E the files you had open.
            |- Alt+W selects more around the caret, Ctrl+/ comments lines, Ctrl+D doubles them.
            |- Hold Alt and click for another caret.
            |
            |A browser keeps some keys for itself (Ctrl+N, Ctrl+T, Ctrl+W). The menus name the ones that work here.
            |
            |"File > Close project" leads to the start page, where you open a folder of your own or download this one.
            |
        """.trimMargin(),
        FRONT to SampleCode.kotlin,
        "src/Main.kt" to """
            |package dev.example.notes
            |
            |fun main() {
            |    var now = 0L
            |    val notebook = Notebook { now++ }
            |    val milk = notebook.add("Buy milk")
            |    notebook.add("Call the plumber")
            |    notebook.apply(milk.id, Change.Rename("Buy oat milk"))
            |    println(notebook.summary())
            |}
            |
        """.trimMargin(),
        "csharp/Cart.cs" to """
            |using System.Collections.Generic;
            |using System.Linq;
            |
            |namespace Example.Shop;
            |
            |/// <summary>What a customer is about to buy.</summary>
            |public sealed class Cart
            |{
            |    private readonly List<Item> items = new();
            |
            |    public decimal Total => items.Sum(item => item.Price * item.Count);
            |
            |    public void Add(string name, decimal price, int count = 1)
            |    {
            |        var there = items.FindIndex(item => item.Name == name);
            |        if (there < 0) items.Add(new Item(name, price, count));
            |        else items[there] = items[there] with { Count = items[there].Count + count };
            |    }
            |
            |    public override string ToString() =>
            |        string.Join("\n", items.Select(item => ${'$'}"{item.Count} x {item.Name}, {item.Price:0.00} each"));
            |}
            |
            |public record Item(string Name, decimal Price, int Count);
            |
        """.trimMargin(),
        "cpp/ring.hpp" to """
            |#pragma once
            |
            |#include <array>
            |#include <cstddef>
            |#include <optional>
            |
            |// The last N values, the oldest first; a new one takes the place of the oldest.
            |template <typename T, std::size_t N>
            |class Ring {
            |public:
            |    void push(T value) {
            |        values_[(first_ + size_) % N] = std::move(value);
            |        if (size_ < N) ++size_;
            |        else first_ = (first_ + 1) % N;
            |    }
            |
            |    std::optional<T> at(std::size_t index) const {
            |        if (index >= size_) return std::nullopt;
            |        return values_[(first_ + index) % N];
            |    }
            |
            |    std::size_t size() const { return size_; }
            |
            |private:
            |    std::array<T, N> values_{};
            |    std::size_t first_ = 0;
            |    std::size_t size_ = 0;
            |};
            |
        """.trimMargin(),
    )
}
