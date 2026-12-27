namespace FastDownloadLink.Core.Model;

/// <summary>Result of fetching a link.</summary>
public abstract class LinkContent
{
    private LinkContent()
    {
    }

    public sealed class Single : LinkContent
    {
        public Single(MediaInfo info) => Info = info;

        public MediaInfo Info { get; }
    }

    public sealed class FileList : LinkContent
    {
        public FileList(MediaList list) => List = list;

        public MediaList List { get; }
    }
}
