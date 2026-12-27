using System.Linq;
using FastDownloadLink.App.Services;
using FastDownloadLink.Core.Model;
using FastDownloadLink.Core.Storage;

namespace FastDownloadLink.App.Text;

/// <summary>Names of model values in the current language.</summary>
public static class ModelText
{
    public const string Separator = " · ";

    public static string Error(ErrorCode code) => AppResources.Text(ErrorKey(code));

    public static string ErrorKey(ErrorCode code) => code switch
    {
        ErrorCode.PlaylistNotSupported => "ErrorPlaylist",
        ErrorCode.DrmProtected => "ErrorDrm",
        ErrorCode.LiveNotSupported => "ErrorLive",
        ErrorCode.ExtractorError => "ErrorExtractor",
        ErrorCode.StoragePermissionDenied => "ErrorFolder",
        ErrorCode.PostprocessError => "ErrorPostprocess",
        ErrorCode.FileLocked => "ErrorRateLimited",
        ErrorCode.NoMediaInList => "ErrorNoFilesInList",
        _ => "Error" + code,
    };

    public static string Name(Platform platform) => platform == Platform.Other ? AppResources.Text("PlatformOther") : platform.ToString();

    public static string Name(FormatChoice choice) =>
        choice == FormatChoice.Original ? AppResources.Text("QualityOriginal") : FileNames.QualityLabel(choice);

    public static string Size(long? bytes) => bytes == null ? "" : Formatters.Bytes(bytes.Value, AppResources.Culture);

    /// <summary>Joins the parts that are not empty.</summary>
    public static string Join(string separator, params string?[] parts) =>
        string.Join(separator, parts.Where(part => !string.IsNullOrEmpty(part)));
}
