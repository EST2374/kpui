package dev.kpui.editor.model

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Asks a real `git` through [fs] about a repository in the empty folder [root], whose commands
 * [shell] runs there; the same for the JVM's disk and the native one.
 */
internal suspend fun checkGit(fs: ProjectFs, root: String, shell: (String) -> Unit) {
    val git = assertNotNull(fs.git)
    assertNull(git.status(root), "no repository")
    // Nothing of the machine's settings: they may sign commits or name another first branch.
    fun run(command: String) = shell("export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
    run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config core.autocrlf false")
    val empty = assertNotNull(git.status(root))
    assertEquals("main" to null, empty.branch to empty.commit)
    fs.createFile("$root/app/Grüße 1.kt")
    fs.write("$root/app/Grüße 1.kt", "one\ntwo\n")
    fs.write("$root/app/Old.kt", "a\nb\nc\nd\ne\nf\n")
    assertEquals(GitChange.Untracked, git.status(root)!!.of("$root/app/Old.kt"))
    run("git add . && git commit -q -m first && git switch -q -c 'feat/x'")
    fs.write("$root/app/Grüße 1.kt", "one\n2\n")
    run("git mv app/Old.kt app/New.kt")
    fs.write("$root/app/New.kt", "a\nb\nc\nd\ne\nF\n")
    fs.createFile("$root/app/more/Loose.kt")

    // The project is a folder of the repository.
    val app = "$root/app"
    val status = assertNotNull(git.status(app))
    assertEquals("feat/x", status.branch)
    assertEquals(true, fs.isFolder(status.folder))
    assertEquals(mapOf("$app/Grüße 1.kt" to GitChange.Modified, "$app/New.kt" to GitChange.Modified, "$app/more" to GitChange.Untracked), status.changes)
    assertEquals("one\ntwo\n", git.committed("$app/Grüße 1.kt", status))
    assertEquals("a\nb\nc\nd\ne\nf\n", git.committed("$app/New.kt", status), "under the name it had")
    assertNull(git.committed("$app/more/Loose.kt", status))
    assertNull(git.committed("$app/Gone.kt", status))
    // What is no text comes as it is: these are no letters in UTF-8.
    run("printf '\\377\\000\\200\\n' > app/one.png && git add app/one.png && git commit -q -m picture -- app/one.png && git mv app/one.png app/two.png")
    val later = assertNotNull(git.status(app))
    val bytes = listOf<Byte>(-1, 0, -128, 10)
    assertEquals(bytes, git.committedBytes("$app/two.png", later)?.toList(), "under the name it had")
    assertEquals(bytes, git.bytesAt(app, "$app/one.png", later.commit!!)?.toList())
    assertNull(git.bytesAt(app, "$app/two.png", later.commit!!))
    assertNull(git.committedBytes("$app/more/Loose.kt", later))
    // Too large for a picture, which is known before it is read.
    run("dd if=/dev/zero of=app/huge.png bs=1048576 count=17 2> /dev/null && git add app/huge.png && git commit -q -m huge -- app/huge.png")
    val refused = assertFailsWith<IllegalStateException> { git.committedBytes("$app/huge.png", later) }
    assertTrue("larger than 16.8 MB" in refused.message.orEmpty(), refused.message)
}

/** Checks branches out in folders of their own, beside a repository in the new folder "shop" of the empty [folder]. */
internal suspend fun checkWorktrees(fs: ProjectFs, folder: String, shell: (String) -> Unit) {
    val git = assertNotNull(fs.git)
    fun run(command: String) = shell("export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
    val root = "$folder/shop"
    val app = "$root/app"
    run("mkdir -p shop/app && cd shop && git init -q -b main && git config user.name T && git config user.email t@example.org && echo one > app/One.kt && git add . && git commit -q -m first && git branch feat/x")
    assertTrue(git.hasWorktrees)
    val alone = git.worktrees(app).single()
    assertEquals(listOf(root, "main", app), listOf(alone.folder, alone.branch, alone.project))
    assertTrue(alone.isMain && alone.isCurrent && alone.commit.length == 40)

    fun branch(name: String, isRemote: Boolean = false) = GitBranch(name, isRemote = isRemote)
    assertNull(git.addWorktree(app, "$folder/shop feat-x", branch("feat/x")))
    assertNull(git.addWorktree(app, "$folder/shop-new", branch("main"), "new"))
    // Each knows of all, and which one it is itself.
    val trees = git.worktrees("$folder/shop feat-x/app")
    assertEquals(listOf("main", "feat/x", "new"), trees.map { it.branch })
    assertEquals(listOf(true, false, false), trees.map { it.isMain })
    assertEquals("$folder/shop feat-x/app", trees.single { it.isCurrent }.project)
    assertEquals("one", fs.read("$folder/shop feat-x/app/One.kt").trim())
    assertEquals("feat/x", git.status("$folder/shop feat-x")?.branch)
    // Git has the last word: a branch is in one folder only, and a folder with files stays as it is.
    assertTrue("feat/x" in git.addWorktree(app, "$folder/shop-2", branch("feat/x")).orEmpty())
    assertTrue("already exists" in git.addWorktree(app, app, branch("main"), "other").orEmpty())

    // What is in no commit is not lost by the way.
    fs.write("$folder/shop feat-x/app/One.kt", "two\n")
    assertNotNull(git.removeWorktree(app, trees[1]))
    assertEquals("two\n", fs.read("$folder/shop feat-x/app/One.kt"))
    assertNull(git.removeWorktree(app, trees[1], changesToo = true))
    assertNull(fs.isFolder("$folder/shop feat-x"))
    // Deleted by somebody else, only the note about it is left.
    run("rm -r shop-new")
    val gone = git.worktrees(app).single { it.branch == "new" }
    assertTrue(gone.isGone)
    assertNull(git.removeWorktree(app, gone))
    assertEquals(listOf("main"), git.worktrees(app).map { it.branch })

    // One of a remote is followed by the branch it gets here.
    run("git clone -q shop clone")
    assertNull(git.addWorktree("$folder/clone", "$folder/clone-x", branch("origin/feat/x", isRemote = true)))
    assertEquals("origin/feat/x", git.status("$folder/clone-x")?.upstream)
    run("cd clone-x && git checkout -q --detach")
    val detached = git.worktrees("$folder/clone").last()
    assertEquals(null to "$folder/clone-x", detached.branch to detached.folder)
}

/**
 * Which programs [git] starts when the editor asks it by itself, in a repository in the empty
 * folder [root] whose settings name some; [settings] is the file that [git] reads as the user's
 * own. Each program leaves a file with its name.
 */
internal suspend fun checkProgramsOfSettings(git: Git, fs: ProjectFs, root: String, settings: String, shell: (String) -> Unit) {
    fun run(command: String) = shell("export GIT_CONFIG_GLOBAL='$settings' GIT_CONFIG_SYSTEM=/dev/null; $command")
    suspend fun started(): List<String> = fs.list("$root/started").map { it.name }.also { run("rm -f started/*") }
    fun program(name: String, then: String = "cat") = "'touch \"$root/started/$name\"; $then'"
    run("mkdir started && git config --global user.name T && git config --global user.email t@example.org && git config --global core.autocrlf false")

    // Files whose time is not the one Git noted, as after unpacking an archive: Git has to compare them.
    val names = listOf("plain", "a=b", "long", "included", "worktree", "users", "both")
    run("git init -q -b main shop && git init -q -b main shop/part && cd shop/part && echo x > part.txt && git add . && git commit -q -m part")
    run("cd shop && for name in ${names.joinToString(" ")}; do echo x > \$name.txt; echo \"\$name.txt filter=\$name\" >> .gitattributes; done && git add . 2>/dev/null && git commit -q -m first")
    run(
        "cd shop && git config filter.plain.clean ${program("plain")} && git config filter.plain.required true && git config 'filter.a=b.clean' ${program("a=b")} " +
            "&& git config filter.long.process ${program("long", "false")} && git config filter.both.clean ${program("both")} " +
            "&& git config --file .git/more filter.included.clean ${program("included")} && git config include.path more " +
            "&& git config extensions.worktreeConfig true && git config --worktree filter.worktree.clean ${program("worktree")}",
    )
    run("cd shop/part && git config filter.part.clean ${program("part")} && echo '* filter=part' > .git/info/attributes")
    run("git config --global filter.users.clean ${program("users")} && git config --global filter.both.clean ${program("users-both")}")
    run("cd shop && printf '#!/bin/sh\\ntouch \"$root/started/hook\"\\n' > .git/hooks/post-index-change && chmod +x .git/hooks/post-index-change")
    // A signed commit, and a program to check it with.
    run(
        "cd shop && printf '#!/bin/sh\\ntouch \"$root/started/signature\"\\nexit 1\\n' > .git/check && chmod +x .git/check && git config gpg.program \"$root/shop/.git/check\" && git config log.showSignature true " +
            "&& printf 'tree %s\\nparent %s\\nauthor T <t@example.org> 1700000000 +0000\\ncommitter T <t@example.org> 1700000000 +0000\\ngpgsig -----BEGIN PGP SIGNATURE-----\\n \\n x\\n -----END PGP SIGNATURE-----\\n\\nsigned\\n' " +
            "\"\$(git rev-parse 'HEAD^{tree}')\" \"\$(git rev-parse HEAD)\" > .git/signed && git reset -q --soft \"\$(git hash-object -t commit -w .git/signed)\"",
    )
    // Another time each: with the one that it noted, Git does not look at a file.
    fun age(year: Int) = run("cd shop && touch -t ${year}01010000 *.txt part/part.txt")
    age(2001)
    started()

    val shop = "$root/shop"
    val asked = listOf<suspend () -> GitStatus?>({ git.status(shop) }, { git.files(shop) })
    for (ask in asked) {
        val status = assertNotNull(ask())
        assertEquals("main" to emptyMap(), status.branch to status.changes)
        assertEquals("x\n", git.committed("$shop/plain.txt", status))
        assertEquals(listOf("users", "users-both"), started(), "only what the user's own settings name")
    }
    assertEquals("signed", git.lastMessage(shop))
    assertEquals(emptyList(), started())
    // A submodule counts as changed once another commit is checked out in it.
    run("cd shop/part && git commit -q --allow-empty -m more")
    started()
    assertEquals(mapOf("$shop/part" to GitChange.Modified), git.status(shop)?.changes)
    started()

    // All of them do start where Git is asked without that care, as in a terminal.
    age(2002)
    run("cd shop && git status > /dev/null 2>&1 && git log -1 > /dev/null 2>&1")
    assertEquals(setOf("a=b", "both", "hook", "included", "long", "part", "plain", "signature", "users", "worktree"), started().toSet())

    // A repository that lacks a file's text, and names a program to fetch it with.
    run(
        "git init -q -b main half && cd half && echo x > a.txt && git add . && git commit -q -m first && git config extensions.partialClone origin && git config remote.origin.promisor true " +
            "&& git config remote.origin.url ssh://nowhere.invalid/half && git config core.sshCommand ${program("fetch", "false")} " +
            "&& blob=\$(git rev-parse HEAD:a.txt) && rm -f .git/objects/\$(echo \$blob | cut -c1-2)/\$(echo \$blob | cut -c3-)",
    )
    val status = assertNotNull(git.files("$root/half"))
    assertNull(git.committed("$root/half/a.txt", status))
    assertEquals(emptyList(), started())
    run("cd half && ! git cat-file blob HEAD:a.txt 2>/dev/null")
    assertEquals(listOf("fetch"), started())
}

/** Commits and rolls back in a repository in the empty folder [root], as [checkGit] asks about one. */
internal suspend fun checkCommits(fs: ProjectFs, root: String, shell: (String) -> Unit) {
    val git = assertNotNull(fs.git)
    // Without the last one `ln -s` copies the file on Windows. A link there also needs an administrator, or the developer mode.
    fun run(command: String) = shell("export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null MSYS=winsymlinks:nativestrict; $command")
    // What a command of Git's prints, through a file: the shell here only tells whether it worked.
    suspend fun said(command: String): String {
        run("git $command > .git/said")
        return fs.read("$root/.git/said").trim()
    }
    suspend fun status(project: String = root): GitStatus = assertNotNull(git.files(project))

    run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config core.autocrlf false && git config core.symlinks true && git config commit.gpgsign false")
    assertNull(git.lastMessage(root))
    fs.createFile("$root/app/One.kt")
    fs.write("$root/app/One.kt", "one\n")
    fs.createFile("$root/app/new/Deep.kt")
    // Each with a text of its own: Git tells a renamed file by its text.
    fs.write("$root/app/new/Deep.kt", "deep down\n")
    fs.write("$root/Star[1].kt", "a star\n")
    fs.write("$root/Star1.kt", "no star\n")
    val app = "$root/app"
    assertEquals(setOf("$app/One.kt", "$app/new/Deep.kt"), status(app).changes.keys, "each new file on its own")
    assertNull(status().remote)

    // The first commit, of some files only, from a folder of the repository; a pattern is only a name (one
    // without a star, which no name on Windows may have).
    assertNull(git.commit(app, listOf("$app/One.kt"), status(app), "First\n\nWith \"quotes\" and # a hash"))
    assertEquals("First\n\nWith \"quotes\" and # a hash", git.lastMessage(root))
    assertEquals("app/One.kt", said("ls-tree -r --name-only HEAD"))
    assertNull(git.commit(root, listOf("$root/Star[1].kt"), status(), "-m is no option"))
    assertEquals(setOf("$app/new/Deep.kt", "$root/Star1.kt"), status().changes.keys)

    // Changed, renamed, deleted; what else is in the index stays there.
    fs.write("$app/One.kt", "two\n")
    run("rm 'Star[1].kt' && git add Star1.kt && git add app/new/Deep.kt && git commit -q -m deep -- app/new/Deep.kt && git mv app/new/Deep.kt app/Up.kt")
    val now = status()
    assertEquals(
        mapOf("$app/One.kt" to GitChange.Modified, "$root/Star[1].kt" to GitChange.Deleted, "$root/Star1.kt" to GitChange.Added, "$app/Up.kt" to GitChange.Modified),
        now.changes,
    )
    assertNull(git.commit(root, now.changes.keys.filter { !it.endsWith("Star1.kt") }, now, "Second"))
    assertEquals(mapOf("$root/Star1.kt" to GitChange.Added), status().changes)
    assertEquals("app/One.kt\napp/Up.kt", said("ls-tree -r --name-only HEAD"))

    // Another message for the last commit alone, then a file more in it.
    val commits = said("rev-list --count HEAD")
    assertNull(git.commit(root, emptyList(), status(), "Second, better", amend = true))
    assertEquals("Second, better", git.lastMessage(root))
    assertEquals(setOf("$root/Star1.kt"), status().changes.keys)
    assertNull(git.commit(root, listOf("$root/Star1.kt"), status(), "Second, whole", amend = true))
    assertEquals(commits, said("rev-list --count HEAD"))
    assertEquals(emptyMap(), status().changes)

    // Back to the last commit: a change, a deleted file, a new name; an added file stays, untold.
    fs.write("$app/One.kt", "three\n")
    run("rm Star1.kt && git mv app/Up.kt app/Down.kt && touch Extra.kt && git add Extra.kt")
    val changed = status()
    for (path in changed.changes.keys) assertNull(git.rollback(root, path, changed), path)
    assertEquals(mapOf("$root/Extra.kt" to GitChange.Untracked), status().changes)
    assertEquals("two\n", fs.read("$app/One.kt"))
    assertEquals(null, fs.isFolder("$app/Down.kt"))

    // A hook of the repository refuses, and what it says is told.
    fs.write("$app/One.kt", "hooked\n")
    run("mkdir -p .git/hooks && printf '#!/bin/sh\\necho no tabs please >&2\\nexit 1\\n' > .git/hooks/pre-commit && chmod +x .git/hooks/pre-commit")
    assertEquals("no tabs please", git.commit(root, listOf("$app/One.kt"), status(), "Hooked"))
    run("rm .git/hooks/pre-commit")
    assertNull(git.commit(root, listOf("$app/One.kt"), status(), "Hooked"))

    checkParts(git, fs, root, ::run)

    // A merge with a conflict goes in as a whole.
    run("git switch -q -c side HEAD~1 && echo side > app/One.kt && echo s > Side.kt && git add . && git commit -q -m side && git switch -q main && ! git merge -q side > /dev/null 2>&1")
    val merge = status()
    assertEquals(true, merge.merging)
    assertEquals(GitChange.Conflicted, merge.of("$app/One.kt"))
    fs.write("$app/One.kt", "both\n")
    assertNull(git.commit(root, listOf("$app/One.kt"), merge, "Merge side"))
    assertEquals(false, status().merging)
    assertEquals(emptyMap(), status().changes)
    assertEquals("1", said("rev-list --count --merges HEAD"))

    // What a push needs to know.
    run("git init -q --bare .git/far && git remote add backup x && git remote add origin .git/far")
    assertEquals("origin" to null, status().let { it.remote to it.upstream })
    run("git push -q -u origin HEAD && git commit -q --allow-empty -m more")
    assertEquals(Triple("origin/main", 1, 0), status().let { Triple(it.upstream, it.ahead, it.behind) })

    // Branches: here, on the remote only, new.
    run("git push -q origin HEAD:refs/heads/theirs && git push -q backup HEAD 2> /dev/null || git fetch -q origin && git remote set-head origin main")
    assertEquals(
        listOf(GitBranch("main", isCurrent = true, upstream = "origin/main"), GitBranch("origin/main", isRemote = true), GitBranch("origin/theirs", isRemote = true), GitBranch("side")),
        git.branches(app).map { it.copy(age = "") }.sortedBy { it.name },
    )
    assertEquals(true, git.branches(root).all { it.age.endsWith(" ago") })
    // What is not committed comes along.
    fs.write("$app/One.kt", "mine\n")
    assertNull(git.switch(root, GitBranch("origin/theirs", isRemote = true)))
    assertEquals(Triple("theirs", "origin/theirs", "mine\n"), status().let { Triple(it.branch, it.upstream, fs.read("$app/One.kt")) })
    assertNull(git.createBranch(root, "feat/new"))
    assertEquals("feat/new", status().branch)
    // Where the other branch has other text in that file Git refuses, and nothing is lost.
    assertEquals(true, git.switch(root, GitBranch("side"))?.contains("\n    app/One.kt\n"))
    assertEquals("feat/new" to "mine\n", status().branch to fs.read("$app/One.kt"))
    assertEquals(true, git.createBranch(root, "no..name")?.contains("no..name"))
    assertEquals(true, git.createBranch(root, "main")?.contains("already exists"))
    // A file with a branch's name is no answer to its name.
    run("git checkout -q -- app/One.kt && touch side")
    assertNull(git.switch(root, GitBranch("side")))
    assertEquals("side\n", fs.read("$app/One.kt"))
    checkExchange(git, root, ::run)
    checkLog(git, root, ::run)
    checkMerges(git, root, ::run)
    checkApplied(git, root, ::run)
    checkRebase(git, fs, root, ::run)
    checkRemoteBranches(git, root, ::run)
    checkStash(git, fs, root, ::run)
    checkRewrite(git, fs, root, ::run)
}

// The last commits in another order, with other messages, several in one, and without one.
private suspend fun checkRewrite(git: Git, fs: ProjectFs, root: String, run: (command: String) -> Unit) {
    run("git checkout -q -f --orphan anew && git rm -r -q -f --cached . && git clean -q -f -d && git config user.email 'me@example.org'")
    for (name in listOf("a", "b", "c", "d")) run("echo $name > $name.txt && git add . && git commit -q -m '$name' -m 'Why $name'")
    suspend fun plan(count: Int) = RewritePlan(git.log(root, count))
    suspend fun RewritePlan.go() = git.rewrite(root, onto, steps)
    suspend fun said() = git.log(root, 9).map { it.message }
    val first = git.log(root, 9).last().id

    // What is after a dollar sign, a quote or a hash is only text.
    val odd = "Say \"b\" 'n' \$HOME `id` ü\n\n# no comment\n\\n"
    assertNull(plan(3).say(2, odd).move(0, 1).go())
    assertEquals(listOf("c\n\nWhy c", "d\n\nWhy d", odd, "a\n\nWhy a"), said())
    assertEquals(first, git.log(root, 9).last().id, "what is older stays")
    assertEquals(emptyMap(), git.files(root)!!.changes)

    // Three in one, the last of them past one that goes away.
    run("echo e > e.txt && git add . && git commit -q -m e && echo f > f.txt && git add . && git commit -q -m f")
    assertNull(plan(5).decide(1, CommitFate.LeaveOut).decide(0, CommitFate.Join).decide(2, CommitFate.Join).go())
    assertEquals(listOf("d\n\nWhy d\n\nc\n\nWhy c\n\nf", odd, "a\n\nWhy a"), said())
    assertEquals(listOf("c.txt", "d.txt", "f.txt"), git.changes(root, git.log(root, 1).single()).map { PathText.name(it.path) }.sorted())
    run("test ! -e e.txt")

    // The very first one too, which has none before it.
    assertNull(plan(3).decide(1, CommitFate.Join).say(2, "The first").go())
    assertEquals(listOf("d\n\nWhy d\n\nc\n\nWhy c\n\nf", "The first"), said())

    // Two that changed the same line do not change places by themselves, and the message is still there at the end.
    run("printf '1\\n' > L.txt && git add . && git commit -q -m one && printf '2\\n' > L.txt && git commit -q -a -m two && printf '3\\n' > L.txt && git commit -q -a -m three")
    val stopped = plan(2).move(0, 1).say(0, "Two, later").say(1, "Three, first")
    assertEquals(true, stopped.go()?.contains("L.txt"))
    assertEquals(listOf(1, 2), git.files(root)!!.rebasing.let { listOf(it?.step, it?.count) }, "the messages are no steps")
    fs.write("$root/L.txt", "3\n")
    assertEquals(true, git.continueRebase(root, emptyList(), git.files(root)!!)?.contains("L.txt"))
    assertEquals(listOf(2, 2), git.files(root)!!.rebasing.let { listOf(it?.step, it?.count) })
    fs.write("$root/L.txt", "2\n")
    assertNull(git.continueRebase(root, emptyList(), git.files(root)!!))
    assertEquals(listOf("Two, later", "Three, first", "one"), said().take(3))
    // One that has nothing left once it is solved is gone, and its message with it.
    assertEquals(true, plan(2).move(0, 1).say(0, "Three again").say(1, "Two again").go()?.contains("L.txt"))
    fs.write("$root/L.txt", "1\n")
    assertNull(git.continueRebase(root, emptyList(), git.files(root)!!))
    assertEquals(listOf("Three again", "one"), said().take(2))

    // What was looked at has to be what is there, and nothing is lost in a merge or in a changed file.
    val old = plan(1).say(0, "Late")
    run("git commit -q --allow-empty -m later")
    assertEquals(true, old.go()?.contains("other commits"))
    assertEquals(1, git.log(root, 1, search = "later").size)
    run("echo mine >> a.txt")
    assertEquals(true, plan(1).say(0, "Dirty").go()?.contains("unstaged"))
    run("git checkout -q -- a.txt && git checkout -q -b aside HEAD~1 && git commit -q --allow-empty -m aside && git checkout -q anew && git merge -q --no-edit aside")
    val merge = git.log(root, 1).single()
    assertEquals(true, git.rewrite(root, merge.parents[0], git.log(root, 9).filter { it.id == merge.id || it.subject == "aside" }.map { RewriteStep(it.id) })?.contains("merge"))
    assertNull(git.files(root)!!.rebasing)

    // What a remote has is known by what was fetched.
    run("git reset -q --hard HEAD~1 && rm -rf .git/away && git init -q --bare .git/away && git remote add away .git/away && git push -q away HEAD~1:refs/heads/x && git fetch -q away")
    assertEquals(1, git.unpushed(root))
}

// A rebase that goes through, one that stops twice, one that is given up; and the push after it.
private suspend fun checkRebase(git: Git, fs: ProjectFs, root: String, run: (command: String) -> Unit) {
    suspend fun now() = git.files(root)!!
    suspend fun subjects() = git.log(root, 10).map { it.subject }
    val base = GitBranch("base")
    run("git remote add origin .git/far && git checkout -q -f -B base && git clean -q -f -d && printf '1\n2\n3\n' > Lines.kt && git add . && git commit -q -m base")
    run("git checkout -q -b fix/lines && echo a > A.kt && git add . && git commit -q -m a && echo b > B.kt && git add . && git commit -q -m b")
    assertNull(git.rebase(root, base), "it is there already")
    assertEquals(listOf("b", "a", "base"), subjects().take(3))
    assertNull(git.exchange(root, GitExchange.Push))
    assertEquals(0, git.replacedBy(root, base), "nothing would move")
    run("git checkout -q base && echo c > C.kt && git add . && git commit -q -m c && git checkout -q fix/lines")
    assertEquals(2, git.replacedBy(root, base))

    // What is not committed keeps Git from it, and stays.
    run("echo mine > A.kt")
    assertEquals(true, git.rebase(root, base)?.contains("unstaged"))
    assertNull(now().rebasing)
    run("test \"$(cat A.kt)\" = mine && git checkout -q -- A.kt")
    // A tag of the same name is not what is meant.
    run("git tag base base~1")
    assertNull(git.rebase(root, base))
    assertEquals(listOf("b", "a", "c", "base"), subjects().take(4))
    // What is pushed is this branch as it was: it is replaced, not pulled.
    assertEquals(listOf(3, 2, true), now().let { listOf(it.ahead, it.behind, it.replaces) })
    assertEquals(true, now().push?.isForced)
    assertEquals(true, git.exchange(root, GitExchange.Push)?.contains("rejected"))
    assertNull(git.exchange(root, GitExchange.ForcePush))
    assertEquals(listOf(0, 0, false), now().let { listOf(it.ahead, it.behind, it.replaces) })
    // Another message for the last commit is the same case; what somebody else pushed is not.
    run("git commit -q --amend -m b2")
    assertEquals(true, now().replaces)
    val say = "git -C .git/third -c user.name=O -c user.email=o@example.org"
    run("git clone -q -b fix/lines .git/far .git/third && $say commit -q --allow-empty -m theirs && $say push -q")
    assertEquals(true, git.exchange(root, GitExchange.ForcePush)?.contains("rejected"), "not fetched")
    assertNull(git.exchange(root, GitExchange.Fetch))
    assertEquals(false, now().replaces)
    assertEquals(true, git.exchange(root, GitExchange.ForcePush)?.contains("rejected"), "fetched, but never in this branch")

    // Two of three commits meet other text; a project may be a folder of the repository.
    run("git tag -d base && git checkout -q -b fix/three base && printf '1\nmine\n3\n' > Lines.kt && git commit -q -a -m one && mkdir -p sub && echo x > sub/X.kt && git add . && git commit -q -m two")
    run("printf '1\nmine, better\n3\n' > Lines.kt && git commit -q -a -m three && git checkout -q base && printf '1\ntheirs\n3\n' > Lines.kt && git commit -q -a -m other && git checkout -q fix/three")
    assertEquals(true, git.rebase(root, base)?.contains("Lines.kt"))
    val first = now()
    assertEquals(Triple("fix/three", GitRebase("base", 1, 3), false), Triple(first.branch, first.rebasing, first.merging))
    assertEquals(GitRebase("base", 1, 3), git.status("$root/sub".takeIf { fs.isFolder(it) == true } ?: root)!!.rebasing, "the quick look knows it as well")
    assertNull(first.push)
    assertEquals(GitChange.Conflicted, first.of("$root/Lines.kt"))
    val conflict = Conflict.allIn(fs.read("$root/Lines.kt"), isRebased = true).single()
    assertEquals("mine\n" to "theirs\n", conflict.keep(ConflictSide.Mine) to conflict.keep(ConflictSide.Theirs))
    fs.write("$root/Lines.kt", "1\nboth\n3\n")
    fs.write("$root/New.kt", "new\n")
    fs.write("$root/Loose.kt", "loose\n")
    assertEquals(true, git.continueRebase(root, listOf("$root/Lines.kt", "$root/New.kt"), now())?.contains("Lines.kt"))
    assertEquals(GitRebase("base", 3, 3), now().rebasing)
    assertEquals(mapOf("$root/Lines.kt" to GitChange.Conflicted, "$root/Loose.kt" to GitChange.Untracked), now().changes)
    // Nothing is left of this one, which then is no commit.
    fs.write("$root/Lines.kt", "1\nboth\n3\n")
    assertNull(git.continueRebase(root, listOf("$root/Lines.kt"), now()))
    assertNull(now().rebasing)
    assertEquals("fix/three" to listOf("two", "one", "other"), now().branch to subjects().take(3))
    run("test -e New.kt && test -e sub/X.kt && rm Loose.kt")

    run("git checkout -q base && printf '1\nagain\n3\n' > Lines.kt && git commit -q -a -m again && git checkout -q fix/three")
    assertEquals(true, git.rebase(root, base)?.contains("Lines.kt"))
    assertNull(git.abortRebase(root))
    assertEquals(Triple("fix/three", null, emptyMap()), now().let { Triple(it.branch, it.rebasing, it.changes) })
    assertEquals(listOf("two", "one", "other"), subjects().take(3))
}

// Every kind of change put away and brought back, what keeps Git from it, and a conflict.
private suspend fun checkStash(git: Git, fs: ProjectFs, root: String, run: (command: String) -> Unit) {
    suspend fun now() = git.files(root)!!
    val app = "$root/Grüße app"
    run("git checkout -q -f -B stashed && git clean -q -f -d && git rm -q -r . && mkdir 'Grüße app'")
    for (name in listOf("Kept", "Edited", "Gone", "Removed", "Old")) {
        fs.createFile("$app/$name.kt")
        fs.write("$app/$name.kt", "$name\n2\n3\n")
    }
    run("git add . && git commit -q -m 'base: with a colon'")
    assertEquals(emptyList(), git.stashes(root))
    suspend fun change() {
        fs.write("$app/Edited.kt", "Edited\nmine\n3\n")
        run("rm 'Grüße app/Gone.kt' && git rm -q 'Grüße app/Removed.kt' && git mv 'Grüße app/Old.kt' 'Grüße app/Name[1].kt'")
        fs.write("$app/New.kt", "new\n")
        fs.write("$app/Told.kt", "told\n")
        run("git add 'Grüße app/Told.kt'")
        fs.write("$app/Kept.kt", "Kept\nstays\n3\n")
        fs.write("$app/Loose.kt", "stays\n")
    }
    change()
    val before = now().changes
    val chosen = before.keys.filter { !it.endsWith("Kept.kt") && !it.endsWith("Loose.kt") }
    assertNull(git.stash(root, chosen, now(), "Half of it\n\nand why"))
    assertEquals(mapOf("$app/Kept.kt" to GitChange.Modified, "$app/Loose.kt" to GitChange.Untracked), now().changes)
    assertEquals("Edited\n2\n3\n", fs.read("$app/Edited.kt"))
    val half = git.stashes(root).single()
    assertEquals("stashed" to "Half of it\n\nand why", half.branch to half.message)
    val files = half.files(git, root).associateBy { it.path.substringAfterLast('/') }
    assertEquals(
        mapOf("Edited.kt" to GitChange.Modified, "Gone.kt" to GitChange.Deleted, "Removed.kt" to GitChange.Deleted, "New.kt" to GitChange.Untracked, "Told.kt" to GitChange.Untracked),
        files.filterKeys { "Old" !in it && "Name" !in it }.mapValues { it.value.change },
    )
    assertEquals("Edited\n2\n3\n" to "Edited\nmine\n3\n", files.getValue("Edited.kt").let { half.before(git, root, it) to half.after(git, root, it) })
    assertEquals("" to "new\n", files.getValue("New.kt").let { half.before(git, root, it) to half.after(git, root, it) })
    assertEquals("Gone\n2\n3\n" to "", files.getValue("Gone.kt").let { half.before(git, root, it) to half.after(git, root, it) })
    assertEquals("Edited\n2\n3\n" to "Edited\nmine\n3\n", files.getValue("Edited.kt").let { half.bytesBefore(git, root, it)?.decodeToString() to half.bytesAfter(git, root, it)?.decodeToString() })
    assertEquals(null to "new\n", files.getValue("New.kt").let { half.bytesBefore(git, root, it) to half.bytesAfter(git, root, it)?.decodeToString() })
    assertNull(half.bytesAfter(git, root, files.getValue("Gone.kt")))
    assertEquals(files.keys, half.files(git, app).map { it.path.substringAfterLast('/') }.toSet(), "the project is a folder of the repository")

    // Another one without a message; the first is found although its number is another now.
    assertNull(git.stash(root, listOf("$app/Kept.kt"), now(), " "))
    assertEquals(listOf("", "Half of it\n\nand why"), git.stashes(root).map { it.message })
    assertEquals("stashed", git.stashes(root).first().branch)
    // What would be written over keeps it from coming back, and then nothing of it comes.
    fs.write("$app/New.kt", "another\n")
    assertEquals("Already there, rename or delete first: Grüße app/New.kt", git.unstash(root, half))
    run("rm 'Grüße app/New.kt'")
    fs.write("$app/Edited.kt", "Edited\nother\n3\n")
    val dirty = now().changes
    assertEquals("Changed since, commit or stash first: Grüße app/Edited.kt", git.unstash(root, half))
    assertEquals(dirty, now().changes)
    run("git checkout -q -- 'Grüße app/Edited.kt'")
    assertNull(git.unstash(root, half))
    assertEquals(listOf(""), git.stashes(root).map { it.message })
    assertEquals("The stash is not there any more", git.dropStash(root, half))
    assertEquals("Edited\nmine\n3\n" to "new\n", fs.read("$app/Edited.kt") to fs.read("$app/New.kt"))
    run("test ! -e 'Grüße app/Gone.kt' && test ! -e 'Grüße app/Removed.kt' && test ! -e 'Grüße app/Old.kt' && test -e 'Grüße app/Name[1].kt' && test -e 'Grüße app/Loose.kt'")
    assertNull(git.dropStash(root, git.stashes(root).single()))

    // The same lines in a commit since: marks as after a merge, and nothing is forgotten.
    run("git reset -q --hard && git clean -q -f -d")
    fs.write("$app/Edited.kt", "Edited\nmine\n3\n")
    assertNull(git.stash(root, listOf("$app/Edited.kt"), now(), "Mine"))
    fs.write("$app/Edited.kt", "Edited\ntheirs\n3\n")
    run("git commit -q -a -m theirs")
    val mine = git.stashes(root).single()
    // A newer Git (2.56 does) names no file here, it says nothing at all; the marks in the file tell it then.
    val against = assertNotNull(git.unstash(root, mine))
    assertTrue("Edited.kt" in against || against == "Git failed and did not say why", against)
    assertEquals(mapOf("$app/Edited.kt" to GitChange.Conflicted), now().changes)
    assertEquals(false, now().merging)
    assertEquals("mine\n", Conflict.allIn(fs.read("$app/Edited.kt")).single().keep(ConflictSide.Theirs))
    fs.write("$app/Edited.kt", "Edited\nboth\n3\n")
    assertNull(git.commit(root, listOf("$app/Edited.kt"), now(), "Both"))
    assertEquals(emptyMap(), now().changes)
    assertEquals(listOf(mine.id), git.stashes(root).map { it.id })
    assertNull(git.dropStash(root, mine))
}

// Deleting on the remote what is deleted for everybody.
private suspend fun checkRemoteBranches(git: Git, root: String, run: (command: String) -> Unit) {
    suspend fun remote() = git.branches(root).filter { it.isRemote }.map { it.name }.toSet()
    // A remote whose name starts as another one's. A newer Git (2.56 does) refuses the name of one and a slash more.
    run("git init -q --bare .git/far2 && (git remote add origin/two .git/far2 2> /dev/null || git remote add origin-two .git/far2) && git checkout -q -b gone/one && git commit -q --allow-empty -m only")
    run("git push -q origin gone/one gone/one:gone/two gone/one:gone/three && git push -q \"$(git remote | grep two)\" gone/one && git checkout -q base && git branch -q -D gone/one")
    val second = if ("origin/two/gone/one" in remote()) "origin/two" else "origin-two"
    val one = GitBranch("origin/gone/one", isRemote = true)
    assertEquals(0, git.onlyOn(root, one), "the others have it as well")
    assertNull(git.deleteBranch(root, one))
    assertEquals(false, one.name in remote())
    run("test -z \"$(git ls-remote origin refs/heads/gone/one)\" && test -n \"$(git ls-remote $second refs/heads/gone/one)\"")
    assertNull(git.deleteBranch(root, GitBranch("$second/gone/one", isRemote = true)))
    run("test -z \"$(git ls-remote $second refs/heads/gone/one)\"")
    // Deleted there by somebody else meanwhile: then it only goes here.
    val two = GitBranch("origin/gone/two", isRemote = true)
    run("git -C .git/far update-ref -d refs/heads/gone/two")
    assertNull(git.deleteBranch(root, two))
    assertEquals(false, two.name in remote())
    // Somebody pushed to it since: it stays.
    val three = GitBranch("origin/gone/three", isRemote = true)
    assertEquals(1, git.onlyOn(root, three))
    run("git -C .git/far update-ref refs/heads/gone/three refs/heads/fix/lines")
    assertEquals(true, git.deleteBranch(root, three)?.contains("gone/three"))
    assertEquals(true, three.name in remote())
    run("test -n \"$(git ls-remote origin refs/heads/gone/three)\"")
}

// Push, pull and fetch without a terminal, with a second clone whose user works on the same branch.
private suspend fun checkExchange(git: Git, root: String, run: (command: String) -> Unit) {
    val other = ".git/other"
    val say = "git -C $other -c user.name=O -c user.email=o@example.org"
    run("git checkout -q -b shared main && git remote remove origin && git remote remove backup")
    assertEquals("The repository has no remote to push to", git.exchange(root, GitExchange.Push))
    run("git remote add origin .git/far")
    assertEquals("origin" to null, git.files(root)!!.let { it.remote to it.upstream })
    assertNull(git.exchange(root, GitExchange.Push))
    assertEquals(Triple("origin/shared", 0, 0), git.files(root)!!.let { Triple(it.upstream, it.ahead, it.behind) })
    run("git clone -q -b shared .git/far $other && echo new > $other/Theirs.kt && $say add . && $say commit -q -m theirs && $say push -q")
    // To look does not change the files yet.
    assertNull(git.exchange(root, GitExchange.Fetch))
    assertEquals(0 to 1, git.files(root)!!.let { it.ahead to it.behind })
    run("test ! -e Theirs.kt && git commit -q --allow-empty -m ours && git config pull.rebase false")
    assertEquals(true, git.exchange(root, GitExchange.Push)?.contains("rejected"))
    // Both have something new: a merge, whose message nobody is asked for.
    assertNull(git.exchange(root, GitExchange.Pull))
    run("test -e Theirs.kt")
    assertEquals(true, git.lastMessage(root)?.startsWith("Merge "))
    assertNull(git.exchange(root, GitExchange.Push))
    assertEquals(0 to 0, git.files(root)!!.let { it.ahead to it.behind })
    // Nobody is asked for a password; ssh is told so, also the one that the settings name.
    run("printf '#!/bin/sh\\necho \"\$@\" > .git/asked\\necho Permission denied >&2\\nexit 255\\n' > .git/ssh && chmod +x .git/ssh")
    run("git config core.sshCommand \"\$PWD/.git/ssh -v\" && git remote set-url origin git@example.org:far.git")
    assertEquals(true, git.exchange(root, GitExchange.Fetch)?.let { "Permission denied" in it && "want a password" in it })
    run("grep -q -e '-v -o BatchMode=yes' .git/asked && git config --unset core.sshCommand && git remote remove origin")
}

// The log, in the repository that [run] runs commands in.
private suspend fun checkLog(git: Git, root: String, run: (command: String) -> Unit) {
    val app = "$root/app"
    // Messages with lines of their own, a merge, a file under both its names.
    run("git checkout -q --orphan story && git rm -rfq . && mkdir -p app && seq 1 20 > app/old.kt && echo x > beside && git add -A && git commit -q -m 'Start here'")
    run("git mv app/old.kt 'app/new ä[1].kt' && echo 21 >> 'app/new ä[1].kt' && git commit -q -am 'Rename it' -m 'Because of\n\ta reason' && git tag v1")
    run("git checkout -q -b twig && echo t > app/twig.kt && git add -A && git commit -q -m 'On the twig' && git checkout -q story")
    run("rm beside && git commit -q -am 'Outside of the project' && git merge -q --no-ff -m 'Merge the twig' twig")
    run("git config log.showSignature true")
    val commits = git.log(app, 10)
    assertEquals(setOf("Merge the twig", "Outside of the project", "On the twig", "Rename it", "Start here"), commits.map { it.subject }.toSet())
    val (merge) = commits
    assertEquals(listOf(2, listOf("story"), "Merge the twig"), listOf(merge.parents.size, merge.names, merge.subject))
    val renamed = commits.single { it.subject == "Rename it" }
    assertEquals(listOf("Because of\n\ta reason", listOf("v1"), 40), listOf(renamed.body, renamed.names, renamed.id.length))
    assertEquals(true, renamed.author.isNotEmpty() && renamed.age.endsWith(" ago"))
    val first = commits.last()
    assertEquals(emptyList(), first.parents)
    assertEquals(listOf(GitCommitFile("$app/new ä[1].kt", GitChange.Modified, "$app/old.kt")), git.changes(app, renamed))
    assertEquals(listOf(GitCommitFile("$app/old.kt", GitChange.Added)), git.changes(app, first))
    assertEquals(listOf(GitCommitFile("$app/twig.kt", GitChange.Added)), git.changes(app, merge))
    assertEquals(listOf(GitCommitFile("$root/beside", GitChange.Deleted)), git.changes(root, commits.single { it.subject.startsWith("Outside") }))
    // Several as if they were one, also from the first of all on, and two that lie apart.
    assertEquals(listOf(GitCommitFile("$app/new ä[1].kt", GitChange.Added)), git.changes(app, listOf(renamed, first).asOne()!!))
    assertEquals(null, listOf(renamed, first).asOne()!!.let { git.textAt(app, "$app/new ä[1].kt", it.parents.single()) })
    assertEquals(
        listOf(GitCommitFile("$app/new ä[1].kt", GitChange.Modified, "$app/old.kt"), GitCommitFile("$app/twig.kt", GitChange.Added)),
        git.changes(app, listOf(merge, first).asOne()!!),
    )
    val numbers = (1..20).joinToString("") { "$it\n" }
    assertEquals(numbers, git.textAt(app, "$app/old.kt", first.id))
    assertEquals(numbers + "21\n", git.textAt(app, "$app/new ä[1].kt", renamed.id))
    assertNull(git.textAt(app, "$app/old.kt", renamed.id))
    // In pages, by a word in any case, by an id's start.
    assertEquals(commits.drop(1).take(2).map { it.id }, git.log(app, 2, skip = 1).map { it.id })
    assertEquals(listOf("On the twig", "Merge the twig").sorted(), git.log(app, 10, search = "TWIG").map { it.subject }.sorted())
    assertEquals(listOf(renamed.id), git.log(app, 10, search = renamed.id.take(7).uppercase()).map { it.id })
    assertEquals(emptyList(), git.log(app, 10, search = "a.reason"))
    assertEquals(
        listOf("Rename it" to "$app/new ä[1].kt", "Start here" to "$app/old.kt"),
        git.log(app, 10, path = "$app/new ä[1].kt").map { it.subject to it.path },
    )
    // Who wrote each line of the committed file, whatever is on the disk, and also when it has a new name since.
    run("git mv 'app/new ä[1].kt' app/moved.kt && echo more >> app/moved.kt")
    val status = git.status(app)!!
    val lines = git.annotate(app, "$app/moved.kt", status)!!
    assertEquals(List(20) { first.id } + renamed.id, lines.map { it.id })
    assertEquals(listOf("$app/old.kt", "$app/new ä[1].kt"), listOf(lines.first().path, lines.last().path))
    assertEquals(listOf("Rename it", renamed.author, 10), listOf(lines.last().subject, lines.last().author, lines.last().date.length))
    assertNull(git.annotate(app, "$app/nowhere.kt", status))
}

// Merging, renaming and deleting branches, from a commit where nothing is changed.
private suspend fun checkMerges(git: Git, root: String, run: (command: String) -> Unit) {
    suspend fun names() = git.branches(root).filter { !it.isRemote }.map { it.name }.toSet()
    suspend fun now() = git.files(root)!!
    run("git checkout -q -f -B trunk && git clean -q -f -d && echo base > Both.kt && git add . && git commit -q -m base")
    run("git checkout -q -b feat/topic && echo t > Topic.kt && git add . && git commit -q -m topic && git commit -q --allow-empty -m more && git checkout -q trunk")
    val topic = GitBranch("feat/topic")
    // A tag of the same name is not what is meant.
    run("git tag feat/topic trunk")
    assertEquals(2, git.onlyOn(root, topic))
    assertNull(git.merge(root, topic))
    run("test -e Topic.kt && test \"$(git rev-parse HEAD)\" = \"$(git rev-parse heads/feat/topic)\"")
    assertEquals(0, git.onlyOn(root, topic))
    // With commits on both sides there is one for the merge, with Git's own message.
    run("git commit -q --allow-empty -m trunk && git checkout -q feat/topic && echo u > Topic.kt && git commit -q -a -m again && git checkout -q trunk")
    assertNull(git.merge(root, topic))
    assertEquals("Merge branch 'feat/topic' into trunk", git.lastMessage(root))

    // Both changed the same line: the merge waits, and can be given up.
    run("git checkout -q feat/topic && echo theirs > Both.kt && git commit -q -a -m theirs && git checkout -q trunk && echo ours > Both.kt && git commit -q -a -m ours")
    assertEquals(true, git.merge(root, topic)?.contains("Both.kt"))
    assertEquals(true to GitChange.Conflicted, now().let { it.merging to it.of("$root/Both.kt") })
    assertEquals("base\n", git.beforeConflict("$root/Both.kt"))
    assertNull(git.beforeConflict("$root/Topic.kt"), "not in conflict")
    assertEquals("ours\n" to "theirs\n", git.sidesOfConflict("$root/Both.kt"))
    assertNull(git.sidesOfConflict("$root/Topic.kt"))
    assertNull(git.abortMerge(root))
    assertNull(git.beforeConflict("$root/Both.kt"))
    assertEquals(false to emptyMap(), now().let { it.merging to it.changes })
    run("test \"$(cat Both.kt)\" = ours")
    assertEquals(true, git.abortMerge(root)?.contains("MERGE_HEAD"))
    // What is not committed is not overwritten.
    run("echo mine > Both.kt")
    assertEquals(true, git.merge(root, topic)?.contains("Both.kt"))
    assertEquals(false, now().merging)
    run("test \"$(cat Both.kt)\" = mine && git checkout -q -- Both.kt")

    assertNull(git.renameBranch(root, topic, "feat/better"))
    assertEquals(true, git.renameBranch(root, GitBranch("feat/better"), "trunk")?.contains("already exists"))
    assertEquals(true, git.renameBranch(root, GitBranch("trunk"), "a..b")?.contains("a..b"))
    assertNull(git.renameBranch(root, GitBranch("trunk"), "stem"))
    assertEquals("stem", now().branch)
    assertEquals(setOf("feat/better", "stem"), names() intersect setOf("feat/topic", "feat/better", "trunk", "stem"))

    // The current one stays; of another it is known what goes with it.
    assertEquals(true, git.deleteBranch(root, GitBranch("stem"))?.contains("stem"))
    assertEquals(1, git.onlyOn(root, GitBranch("feat/better")))
    run("git tag kept feat/better")
    assertEquals(0, git.onlyOn(root, GitBranch("feat/better")))
    assertNull(git.deleteBranch(root, GitBranch("feat/better")))
    assertEquals(false, "feat/better" in names())
}

// Takes commits back and brings them over from another branch, whose log can be read from here.
private suspend fun checkApplied(git: Git, root: String, run: (command: String) -> Unit) {
    suspend fun now() = git.files(root)!!
    suspend fun last() = git.log(root, 1).single()
    run("git checkout -q -f -B stem && git clean -q -f -d && echo base > Same.kt && git add . && git commit -q -m base")
    run("git checkout -q -b feat/side && echo n > Side.kt && git add . && GIT_AUTHOR_NAME=Mina git commit -q -m 'Something new' -m 'With a reason'")
    run("echo theirs > Same.kt && git commit -q -a -m 'Another line' && git checkout -q stem && echo ours > Same.kt && git commit -q -a -m 'Our line'")
    val side = GitBranch("feat/side")
    val there = git.log(root, 9, branch = side, onlyNew = true)
    assertEquals(listOf("Another line", "Something new"), there.map { it.subject })
    assertEquals(listOf("Another line", "Something new", "base"), git.log(root, 3, branch = side).map { it.subject })
    assertEquals(listOf("Something new"), git.log(root, 9, path = "$root/Side.kt", branch = side).map { it.subject })
    assertEquals(emptyList(), git.log(root, 9, branch = GitBranch("nowhere")))
    // All of them, since commits of the same second come in any order.
    assertEquals(setOf("Our line", "Another line", "Something new", "base"), git.log(root, 1_000, everywhere = true).map { it.subject }.toSet() intersect setOf("Our line", "Another line", "Something new", "base"))
    val (line, new) = there
    assertEquals(listOf(false, true), listOf(git.has(root, new), git.has(root, last())))

    // With its message and who wrote it, and what is changed in other files stays.
    run("echo mine > New.kt && git add New.kt && git commit -q -m new && echo more >> New.kt")
    assertNull(git.apply(root, new, GitApply.CherryPick))
    assertEquals(listOf("Something new", "With a reason", "Mina"), last().let { listOf(it.subject, it.body, it.author) })
    assertEquals(mapOf("$root/New.kt" to GitChange.Modified), now().changes)
    // It is another commit, but nothing new any more.
    assertEquals(listOf(line.id), git.log(root, 9, branch = side, onlyNew = true).map { it.id })
    assertEquals("All that ${new.shortId} changed is here already", git.apply(root, new, GitApply.CherryPick))
    assertNull(now().waitsFor)
    run("git checkout -q -- New.kt")

    // Both changed the same line: the commit waits, and goes in as a whole with its author, or is given up.
    assertEquals(true, git.apply(root, line, GitApply.CherryPick)?.contains("Same.kt"))
    assertEquals(listOf(GitApply.CherryPick, false, "cherry-pick", GitChange.Conflicted), now().let { listOf(it.applying, it.merging, it.waitsFor, it.of("$root/Same.kt")) })
    assertNull(git.abortApply(root, GitApply.CherryPick))
    assertEquals(null to emptyMap(), now().let { it.applying to it.changes })
    run("test \"$(cat Same.kt)\" = ours && git config user.name Jon")
    git.apply(root, line, GitApply.CherryPick)
    run("echo both > Same.kt && echo x > Untold.kt")
    assertNull(git.commit(root, listOf("$root/Same.kt"), now(), "Both lines"))
    assertEquals(listOf("Both lines", line.author), last().let { listOf(it.subject, it.author) })
    assertEquals(null to mapOf("$root/Untold.kt" to GitChange.Untracked), now().let { it.waitsFor to it.changes })

    // Taken back, and nothing is left of it then.
    val both = last()
    assertNull(git.apply(root, both, GitApply.Revert))
    assertEquals("Revert \"Both lines\"", last().subject)
    run("test \"$(cat Same.kt)\" = ours")
    assertEquals("Nothing of ${both.shortId} is left to take back", git.apply(root, both, GitApply.Revert))
    assertNull(now().waitsFor)
    run("echo later > Same.kt")
    assertEquals(true, git.apply(root, last(), GitApply.Revert)?.contains("Same.kt"), "what is not committed is not overwritten")
    assertEquals(null to GitChange.Modified, now().let { it.waitsFor to it.of("$root/Same.kt") })
    run("git commit -q -a -m later")
    assertEquals(true, git.apply(root, both, GitApply.Revert)?.contains("Same.kt"))
    assertEquals(GitApply.Revert, now().applying)
    assertNull(git.abortApply(root, GitApply.Revert))
    // Of a merge what it brought.
    run("rm Untold.kt && git checkout -q -b sprig HEAD^ && echo t > Twig.kt && git add . && git commit -q -m twig && git checkout -q stem && git merge -q --no-ff -m merged sprig")
    assertNull(git.apply(root, last(), GitApply.Revert))
    run("test ! -e Twig.kt && test \"$(cat Same.kt)\" = later && git branch -q -D feat/side sprig")
}

// Commits a part of what changed in a file; leaves everything committed.
private suspend fun checkParts(git: Git, fs: ProjectFs, root: String, run: (String) -> Unit) {
    val app = "$root/app"
    suspend fun said(command: String): String {
        run("git $command > .git/said")
        return fs.read("$root/.git/said")
    }
    suspend fun status(): GitStatus = assertNotNull(git.files(root))
    val lines = (1..9).joinToString("") { "$it\n" }
    val names = listOf("Part ü.sh", "Was.kt", "Whole.kt", "Gone.kt")
    for (name in names) fs.write("$app/$name", "// $name\n$lines")
    // Told to Git as well: Windows has no such mark for it to see.
    run("cd app && chmod +x 'Part ü.sh' && git add . && git update-index --chmod=+x 'Part ü.sh' && git commit -q -m parts && git rm -q Gone.kt && git mv Was.kt Is.kt")
    val new = lines.replace("2\n", "two\n").replace("8\n", "eight\n")
    val part = lines.replace("2\n", "two\n")
    fs.write("$app/Part ü.sh", "// Part ü.sh\n$new")
    fs.write("$app/Is.kt", "// Was.kt\n$new")
    fs.write("$app/Whole.kt", "// Whole.kt\n$new")
    fs.write("$app/New.kt", "new\n")
    // Something else that waits in the index is not taken along, nor lost.
    fs.write("$app/One.kt", "in the index\n")
    run("git add app/One.kt && echo later > app/One.kt")
    val before = status()
    val paths = listOf("Part ü.sh", "Is.kt", "Whole.kt", "Gone.kt", "New.kt").map { "$app/$it" }
    val parts = mapOf("$app/Part ü.sh" to "// Part ü.sh\n$part", "$app/Is.kt" to "// Was.kt\n$part")

    // One that a hook refuses changes nothing.
    val index = said("ls-files --stage")
    run("printf '#!/bin/sh\\ngit diff --cached --name-only | grep -q One.kt || echo not now >&2\\nexit 1\\n' > .git/hooks/pre-commit && chmod +x .git/hooks/pre-commit")
    assertEquals("not now", git.commit(app, paths, before, "Parts", parts = parts))
    assertEquals(index, said("ls-files --stage"))
    run("rm .git/hooks/pre-commit")

    // From a folder of the repository, as the project may be one.
    assertNull(git.commit(app, paths, before, "Parts", parts = parts))
    assertEquals("Parts", git.lastMessage(root))
    assertEquals("A\tapp/New.kt\nD\tapp/Gone.kt\nD\tapp/Was.kt\nA\tapp/Is.kt\nM\tapp/Part ü.sh\nM\tapp/Whole.kt\n".lines().sorted(), said("-c core.quotePath=false show --format= --name-status --no-renames").lines().sorted())
    assertEquals("// Part ü.sh\n$part", said("cat-file blob 'HEAD:app/Part ü.sh'"))
    assertEquals("// Was.kt\n$part", said("cat-file blob HEAD:app/Is.kt"))
    assertEquals("// Whole.kt\n$new", said("cat-file blob HEAD:app/Whole.kt"))
    assertEquals("100755", said("ls-tree HEAD 'app/Part ü.sh'").substringBefore(' '), "it can still be run")
    // The files are as they were, and the rest of what changed waits.
    assertEquals("// Part ü.sh\n$new", fs.read("$app/Part ü.sh"))
    val after = status()
    assertEquals(mapOf("$app/Part ü.sh" to GitChange.Modified, "$app/Is.kt" to GitChange.Modified, "$app/One.kt" to GitChange.Modified), after.changes - "$root/Extra.kt")
    assertEquals("in the index\n", said("cat-file blob :app/One.kt"))
    assertEquals(emptyList(), fs.list(after.folder).map { it.name }.filter { it.startsWith("kpui-commit") })

    // Of a new file a part too, whether it was added already or not, and it can be run if the file can.
    fs.write("$app/Fresh.sh", "one\ntwo\n")
    fs.write("$app/Told.kt", "one\ntwo\n")
    run("chmod +x app/Fresh.sh && git add app/Told.kt && ln -s One.kt app/Link.kt")
    val fresh = listOf("$app/Fresh.sh", "$app/Told.kt")
    assertEquals("Link.kt can only be committed as a whole", git.commit(app, listOf("$app/Link.kt"), status(), "Link", parts = mapOf("$app/Link.kt" to "x")))
    assertNull(git.commit(app, fresh, status(), "Fresh", parts = mapOf(fresh[0] to "one\n", fresh[1] to "two\n")))
    assertEquals("A\tapp/Fresh.sh\nA\tapp/Told.kt\n", said("show --format= --name-status"))
    assertEquals("one\ntwo\n", said("cat-file blob HEAD:app/Fresh.sh") + said("cat-file blob HEAD:app/Told.kt"))
    // Windows does not say of a file whether it can be run, and Git knows that it does not.
    val runs = said("config core.filemode").trim() == "true"
    assertEquals(if (runs) "100755" else "100644", said("ls-tree HEAD app/Fresh.sh").substringBefore(' '))
    assertEquals(listOf(GitChange.Modified, GitChange.Modified), fresh.map { status().changes[it] }, "the rest waits")
    assertEquals("one\ntwo\n", fs.read(fresh[0]))
    assertEquals("in the index\n", said("cat-file blob :app/One.kt"))
    run("git reset -q --soft HEAD^ && git reset -q -- app/Fresh.sh app/Told.kt && rm app/Fresh.sh app/Told.kt app/Link.kt")

    // Into the last commit; and not onto one that nobody has seen.
    assertNull(git.commit(root, listOf("$app/Is.kt"), after, "Parts, more", amend = true, parts = mapOf("$app/Is.kt" to "// Was.kt\n${lines.replace("8\n", "eight\n")}")))
    assertEquals("// Was.kt\n${lines.replace("8\n", "eight\n")}", said("cat-file blob HEAD:app/Is.kt"))
    assertEquals(true, git.commit(root, listOf("$app/Is.kt"), after, "Late", parts = mapOf("$app/Is.kt" to "x\n"))?.startsWith("There is another commit since"))
    assertEquals("Parts, more", git.lastMessage(root))

    // Git's own way with line breaks applies: plain ones in the repository, whatever the text has.
    run("echo '*.kt text eol=crlf' > .git/info/attributes")
    fs.write("$app/Whole.kt", "// Whole.kt\r\n${lines.replace("\n", "\r\n")}")
    assertNull(git.commit(root, listOf("$app/Whole.kt"), status(), "Breaks", parts = mapOf("$app/Whole.kt" to "// Whole.kt\n$part")))
    assertEquals("// Whole.kt\n$part", said("cat-file blob HEAD:app/Whole.kt"))
    run("rm .git/info/attributes && git add app && git commit -q -m rest && rm 'app/Part ü.sh' && ln -s One.kt 'app/Part ü.sh' && git add app && git commit -q -m link && ln -sfn New.kt 'app/Part ü.sh'")
    // What a link leads to is no text with lines.
    assertEquals("Part ü.sh can only be committed as a whole", git.commit(root, listOf("$app/Part ü.sh"), status(), "Link", parts = mapOf("$app/Part ü.sh" to "x")))
    run("git checkout -q -- . && printf 'hooked\\n' > app/One.kt && git commit -q -a -m One")
    assertEquals(setOf("$root/Extra.kt"), status().changes.keys)
}
