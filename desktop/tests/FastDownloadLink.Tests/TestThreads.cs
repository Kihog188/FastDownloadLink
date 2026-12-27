using System.Runtime.CompilerServices;
using System.Threading;

namespace FastDownloadLink.Tests
{
    internal static class TestThreads
    {
        /// <summary>
        /// Many tests run at the same time and some block their thread. The pool adds threads so slowly that the others
        /// would wait for seconds and run into time limits.
        /// </summary>
#pragma warning disable CA2255 // Meant for libraries; nothing else runs before the first test.
        [ModuleInitializer]
#pragma warning restore CA2255
        internal static void Provide()
        {
            ThreadPool.GetMinThreads(out var workers, out var completionPorts);
            ThreadPool.SetMinThreads(System.Math.Max(workers, 64), System.Math.Max(completionPorts, 64));
        }
    }
}

namespace System.Runtime.CompilerServices
{
    /// <summary>Known to the compiler, but not part of .NET Framework.</summary>
    [AttributeUsage(AttributeTargets.Method)]
    internal sealed class ModuleInitializerAttribute : Attribute
    {
    }
}
