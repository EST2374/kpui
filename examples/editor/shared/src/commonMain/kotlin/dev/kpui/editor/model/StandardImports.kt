package dev.kpui.editor.model

/**
 * Where the names of the standard libraries come from, for imports without a language server:
 * the classes, functions and macros one writes every day, in Kotlin (the JDK, kotlinx.coroutines,
 * kotlin.test), C# (.NET, EF Core, xUnit, ASP.NET Core), C and C++. A key is a name as
 * [Imports.missing] asks for it: `File`, `.Where` for an extension method, `std::vector`.
 */
object StandardImports {
    /** What imports [key] in [language]; empty when it is not known. */
    fun targets(language: ImportLanguage, key: String): List<String> = when (language) {
        ImportLanguage.Kotlin -> KOTLIN[key]
        ImportLanguage.CSharp -> CSHARP[key]
        ImportLanguage.C -> C[key]?.let { listOf(it.first) }
        ImportLanguage.Cpp -> CPP[key] ?: C[key]?.let { listOf(it.second) }
    } ?: emptyList()

    /** The plain names [language] knows, for completion: no members, no `std::`. */
    fun names(language: ImportLanguage): Collection<String> = when (language) {
        ImportLanguage.Kotlin -> KOTLIN.keys
        ImportLanguage.CSharp -> CSHARP.keys.filter { !it.startsWith(".") }
        ImportLanguage.C, ImportLanguage.Cpp -> C.keys
    }

    private fun table(vararg groups: Pair<String, String>): Map<String, List<String>> {
        val out = HashMap<String, MutableList<String>>()
        for ((target, names) in groups) for (name in names.split(' ').filter { it.isNotEmpty() }) out.getOrPut(name) { ArrayList() } += target
        return out
    }

    // Kotlin: package.Name for each name; a name in two packages is offered with both.
    private val KOTLIN: Map<String, List<String>> = run {
        val packages = listOf(
            "java.io" to "File IOException InputStream OutputStream BufferedReader BufferedWriter PrintWriter Reader Writer Serializable FileNotFoundException UncheckedIOException Closeable",
            "java.util" to "Date UUID Locale Scanner Optional Objects Calendar Timer Properties Base64 BitSet Collections Arrays",
            "java.util.concurrent" to "ConcurrentHashMap Executors ExecutorService TimeUnit CountDownLatch CompletableFuture ConcurrentLinkedQueue LinkedBlockingQueue",
            "java.util.concurrent.atomic" to "AtomicInteger AtomicLong AtomicBoolean AtomicReference",
            "java.util.regex" to "Pattern Matcher",
            "java.time" to "LocalDate LocalDateTime LocalTime Instant ZonedDateTime ZoneId ZoneOffset Period DayOfWeek Month Year Clock Duration",
            "java.time.format" to "DateTimeFormatter",
            "java.math" to "BigDecimal BigInteger RoundingMode",
            "java.nio.file" to "Path Paths Files StandardOpenOption",
            "java.nio.charset" to "StandardCharsets Charset",
            "java.net" to "URL URI HttpURLConnection Socket ServerSocket InetAddress",
            "java.sql" to "Connection DriverManager PreparedStatement ResultSet SQLException Timestamp",
            "kotlin.math" to "sqrt abs max min floor ceil round sin cos tan atan2 ln log10 log2 exp PI E hypot sign cbrt",
            "kotlin.random" to "Random",
            "kotlin.time" to "Duration measureTime TimeSource",
            "kotlin.reflect" to "KClass KProperty KFunction",
            "kotlin.properties" to "Delegates ReadOnlyProperty ReadWriteProperty",
            "kotlin.system" to "exitProcess measureTimeMillis measureNanoTime",
            "kotlin.concurrent" to "thread",
            "kotlin.test" to "Test BeforeTest AfterTest Ignore assertEquals assertNotEquals assertTrue assertFalse assertNull assertNotNull assertFailsWith assertContentEquals assertIs assertSame fail",
            "kotlin.coroutines" to "CoroutineContext EmptyCoroutineContext suspendCoroutine",
            "kotlinx.coroutines" to "runBlocking launch async delay withContext coroutineScope supervisorScope Dispatchers CoroutineScope Job Deferred SupervisorJob MainScope GlobalScope yield withTimeout withTimeoutOrNull awaitAll joinAll isActive ensureActive CompletableDeferred CoroutineStart",
            "kotlinx.coroutines.flow" to "Flow MutableStateFlow StateFlow MutableSharedFlow SharedFlow flow flowOf emptyFlow combine",
            "kotlinx.coroutines.channels" to "Channel ReceiveChannel SendChannel",
            "kotlinx.coroutines.sync" to "Mutex Semaphore withLock",
            "kotlinx.serialization" to "Serializable SerialName Transient",
            "kotlinx.serialization.json" to "Json JsonObject JsonElement JsonArray JsonPrimitive",
            "org.junit.jupiter.api" to "BeforeEach AfterEach DisplayName Assertions",
        )
        val out = HashMap<String, MutableList<String>>()
        for ((pkg, names) in packages) for (name in names.split(' ')) out.getOrPut(name) { ArrayList() } += "$pkg.$name"
        out
    }

    // C#: the namespace of each name; `.Name` is an extension method, which needs its namespace too.
    private val CSHARP: Map<String, List<String>> = table(
        "System" to "DateTime DateOnly TimeOnly TimeSpan DateTimeOffset Guid Math Console Exception ArgumentException ArgumentNullException " +
            "ArgumentOutOfRangeException InvalidOperationException NotImplementedException NotSupportedException FormatException " +
            "NullReferenceException IndexOutOfRangeException HashCode Random Convert Environment Func Action Predicate " +
            "Lazy Uri Tuple ValueTuple IDisposable IAsyncDisposable IComparable IEquatable ICloneable StringComparison StringComparer " +
            "DayOfWeek Serializable SerializableAttribute Obsolete Version Array Enum Type Attribute AttributeUsage EventArgs EventHandler " +
            "Activator GC Buffer BitConverter Nullable Int32 Int64 Decimal Double Boolean Char Byte Object String MathF",
        "System.Collections.Generic" to "List Dictionary HashSet Queue Stack IEnumerable IEnumerator ICollection IList IDictionary ISet " +
            "IReadOnlyList IReadOnlyCollection IReadOnlyDictionary KeyValuePair LinkedList SortedDictionary SortedSet SortedList " +
            "IEqualityComparer IComparer Comparer EqualityComparer KeyNotFoundException PriorityQueue",
        "System.Linq" to "Enumerable IQueryable IOrderedEnumerable IGrouping .Where .Select .SelectMany .OrderBy .OrderByDescending .ThenBy " +
            ".ThenByDescending .GroupBy .ToList .ToArray .ToDictionary .ToHashSet .ToLookup .FirstOrDefault .First .Single " +
            ".SingleOrDefault .LastOrDefault .Last .Any .All .Count .Sum .Average .Distinct .DistinctBy .MaxBy .MinBy .Skip .Take " +
            ".SkipWhile .TakeWhile .Aggregate .Zip .Except .Intersect .Union .Chunk .Reverse .SequenceEqual .Cast .OfType .AsEnumerable .ElementAt",
        "System.Text" to "StringBuilder Encoding",
        "System.Text.Json" to "JsonSerializer JsonSerializerOptions JsonDocument JsonElement",
        "System.Text.Json.Serialization" to "JsonPropertyName JsonIgnore JsonConverter JsonStringEnumConverter",
        "System.Text.RegularExpressions" to "Regex Match RegexOptions",
        "System.IO" to "File Path Directory StreamReader StreamWriter FileInfo DirectoryInfo Stream MemoryStream FileStream FileMode IOException",
        "System.Threading" to "CancellationToken CancellationTokenSource Thread Interlocked SemaphoreSlim Monitor Timer",
        "System.Threading.Tasks" to "Task ValueTask Parallel TaskCompletionSource",
        "System.Diagnostics" to "Debug Stopwatch Process Trace",
        "System.Globalization" to "CultureInfo NumberStyles DateTimeStyles",
        "System.Net" to "HttpStatusCode WebUtility",
        "System.Net.Http" to "HttpClient HttpResponseMessage HttpRequestMessage HttpMethod",
        "System.Net.Http.Json" to ".GetFromJsonAsync .PostAsJsonAsync .ReadFromJsonAsync",
        "System.ComponentModel.DataAnnotations" to "Key Required MaxLength MinLength StringLength EmailAddress RegularExpression Range Phone",
        "System.ComponentModel.DataAnnotations.Schema" to "Table Column NotMapped ForeignKey DatabaseGenerated DatabaseGeneratedOption InverseProperty",
        "Microsoft.EntityFrameworkCore" to "DbContext DbSet ModelBuilder DbContextOptions DbContextOptionsBuilder DbUpdateException " +
            "DbUpdateConcurrencyException EntityState Owned Keyless PrimaryKey Index Precision DeleteBehavior EF " +
            ".Include .ThenInclude .ToListAsync .ToArrayAsync .FirstOrDefaultAsync .FirstAsync .SingleOrDefaultAsync .SingleAsync .AnyAsync " +
            ".AllAsync .CountAsync .SumAsync .AsNoTracking .ExecuteDeleteAsync .ExecuteUpdateAsync .ExecuteDelete .ExecuteUpdate " +
            ".UseSqlite .UseSqlServer .UseNpgsql .UseInMemoryDatabase .UseLazyLoadingProxies .HasConversion .FromSqlRaw .LoadAsync",
        "Microsoft.EntityFrameworkCore.Metadata.Builders" to "EntityTypeBuilder OwnedNavigationBuilder PropertyBuilder",
        "Microsoft.EntityFrameworkCore.ChangeTracking" to "ValueComparer ChangeTracker EntityEntry",
        "Microsoft.EntityFrameworkCore.Storage.ValueConversion" to "ValueConverter",
        "Microsoft.Data.Sqlite" to "SqliteConnection SqliteException",
        "Xunit" to "Fact Theory InlineData MemberData ClassData Assert IClassFixture Collection CollectionDefinition",
        "Xunit.Abstractions" to "ITestOutputHelper",
        "Bogus" to "Faker Randomizer",
        "Microsoft.AspNetCore.Mvc" to "ControllerBase Controller ApiController Route HttpGet HttpPost HttpPut HttpDelete HttpPatch IActionResult " +
            "ActionResult FromBody FromRoute FromQuery FromServices ProducesResponseType ProblemDetails",
        "Microsoft.AspNetCore.Builder" to "WebApplication WebApplicationBuilder",
        "Microsoft.AspNetCore.Http" to "IResult Results TypedResults HttpContext StatusCodes IFormFile",
        "Microsoft.Extensions.DependencyInjection" to "IServiceCollection ServiceProvider IServiceProvider .AddDbContext .AddScoped .AddSingleton .AddTransient",
        "Microsoft.Extensions.Logging" to "ILogger ILoggerFactory LogLevel",
        "Microsoft.Extensions.Configuration" to "IConfiguration",
    )

    // C: the header in C and in C++ for each name.
    private val C: Map<String, Pair<String, String>> = run {
        val headers = listOf(
            Triple("<stdio.h>", "<cstdio>", "printf scanf fprintf sprintf snprintf sscanf fscanf puts fputs fgets gets fopen fclose fread fwrite fseek ftell rewind getchar putchar getc putc perror FILE EOF stdin stdout stderr fflush remove rename"),
            Triple("<stdlib.h>", "<cstdlib>", "malloc calloc realloc free exit atoi atol atof strtol strtod rand srand qsort bsearch EXIT_SUCCESS EXIT_FAILURE system getenv abort RAND_MAX"),
            Triple("<string.h>", "<cstring>", "strlen strcpy strncpy strcmp strncmp strcat strncat memcpy memset memmove memcmp strchr strrchr strstr strtok strdup"),
            Triple("<math.h>", "<cmath>", "sqrt pow sin cos tan asin acos atan atan2 fabs floor ceil round log log10 log2 exp fmod hypot M_PI INFINITY NAN isnan isinf"),
            Triple("<stdint.h>", "<cstdint>", "int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t intptr_t uintptr_t INT32_MAX UINT8_MAX SIZE_MAX"),
            Triple("<stddef.h>", "<cstddef>", "size_t ptrdiff_t offsetof"),
            Triple("<stdbool.h>", "<cstdbool>", ""),
            Triple("<time.h>", "<ctime>", "time clock time_t clock_t CLOCKS_PER_SEC difftime localtime strftime"),
            Triple("<ctype.h>", "<cctype>", "isdigit isalpha isalnum isspace isupper islower toupper tolower ispunct"),
            Triple("<assert.h>", "<cassert>", "assert"),
            Triple("<errno.h>", "<cerrno>", "errno"),
            Triple("<limits.h>", "<climits>", "INT_MAX INT_MIN UINT_MAX LONG_MAX LONG_MIN CHAR_BIT"),
            Triple("<stdarg.h>", "<cstdarg>", "va_list va_start va_end va_arg"),
            Triple("<signal.h>", "<csignal>", "signal SIGINT SIGTERM raise"),
            Triple("<unistd.h>", "<unistd.h>", "sleep usleep fork getpid read write close pipe"),
            Triple("<pthread.h>", "<pthread.h>", "pthread_t pthread_create pthread_join pthread_mutex_t pthread_mutex_lock pthread_mutex_unlock"),
        )
        val out = HashMap<String, Pair<String, String>>()
        for ((c, cpp, names) in headers) for (name in names.split(' ').filter { it.isNotEmpty() }) out[name] = c to cpp
        out
    }

    // C++: the header of each name of the standard library, as std::name.
    private val CPP: Map<String, List<String>> = run {
        val headers = listOf(
            "<vector>" to "vector", "<string>" to "string getline to_string stoi stol stod stof", "<string_view>" to "string_view",
            "<iostream>" to "cout cin cerr clog endl", "<ostream>" to "ostream", "<istream>" to "istream", "<map>" to "map multimap", "<unordered_map>" to "unordered_map",
            "<set>" to "set multiset", "<unordered_set>" to "unordered_set", "<list>" to "list", "<forward_list>" to "forward_list",
            "<deque>" to "deque", "<queue>" to "queue priority_queue", "<stack>" to "stack", "<array>" to "array",
            "<utility>" to "pair make_pair move swap forward exchange", "<tuple>" to "tuple make_tuple tie get",
            "<algorithm>" to "sort stable_sort find find_if count count_if min max min_element max_element reverse for_each transform remove remove_if unique binary_search lower_bound upper_bound fill copy any_of all_of none_of clamp",
            "<numeric>" to "accumulate iota reduce gcd lcm", "<memory>" to "unique_ptr shared_ptr weak_ptr make_unique make_shared",
            "<functional>" to "function bind hash less greater", "<optional>" to "optional nullopt make_optional", "<variant>" to "variant visit holds_alternative",
            "<any>" to "any any_cast", "<thread>" to "thread this_thread", "<mutex>" to "mutex lock_guard unique_lock scoped_lock",
            "<condition_variable>" to "condition_variable", "<future>" to "future promise async", "<atomic>" to "atomic",
            "<chrono>" to "chrono", "<fstream>" to "ifstream ofstream fstream", "<sstream>" to "stringstream istringstream ostringstream",
            "<iomanip>" to "setw setprecision setfill fixed", "<exception>" to "exception terminate",
            "<stdexcept>" to "runtime_error invalid_argument out_of_range logic_error domain_error length_error overflow_error",
            "<limits>" to "numeric_limits", "<span>" to "span", "<format>" to "format", "<print>" to "print println",
            "<regex>" to "regex regex_match regex_search regex_replace smatch", "<filesystem>" to "filesystem", "<bitset>" to "bitset",
            "<random>" to "random_device mt19937 mt19937_64 uniform_int_distribution uniform_real_distribution normal_distribution",
            "<initializer_list>" to "initializer_list", "<iterator>" to "begin end distance advance next prev back_inserter",
            "<cstddef>" to "size_t byte", "<cstdint>" to "int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t",
            "<cmath>" to "abs sqrt pow sin cos tan floor ceil round", "<cstdlib>" to "rand srand exit",
            "<cstdio>" to "printf", "<cstring>" to "memcpy strlen strcmp",
        )
        val out = HashMap<String, MutableList<String>>()
        for ((header, names) in headers) for (name in names.split(' ')) out.getOrPut("std::$name") { ArrayList() } += header
        out
    }
}
