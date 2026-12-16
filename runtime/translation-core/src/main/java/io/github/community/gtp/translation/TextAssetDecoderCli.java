package io.github.community.gtp.translation;

import java.io.Reader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Properties;

/** Host-side batch consumer of the same decoder interface used by Engine Adapters. */
public final class TextAssetDecoderCli {
  private TextAssetDecoderCli() {}

  public static void main(String[] args) throws Exception {
    if (args.length != 3) {
      throw new IllegalArgumentException("用法: TextAssetDecoderCli <profile.properties> <input-directory> <output-directory>");
    }
    Properties profile = new Properties();
    try (Reader input = Files.newBufferedReader(Paths.get(args[0]), StandardCharsets.UTF_8)) { profile.load(input); }
    String packageName = TextAssetDecoder.requireText(profile.getProperty("packageName"), "packageName");
    String profileRef = TextAssetDecoder.requireText(profile.getProperty("profileRef"), "profileRef");
    String codec = profile.getProperty("codec", "standard");
    TextAssetDecoder decoder;
    if ("aes-cbc-utf8".equals(codec)) {
      decoder = new TextAssetDecoderRegistry(Arrays.asList(new AesCbcTextAssetDecoderAdapter(
          profileRef, packageName, profileRef, hex(profile.getProperty("keyHex")), hex(profile.getProperty("ivHex")))));
    } else if ("standard".equals(codec)) {
      decoder = new CompositeTextAssetDecoder();
    } else {
      throw new IllegalArgumentException("未注册 codec: " + codec);
    }
    Path output = Paths.get(args[2]);
    Files.createDirectories(output);
    int decoded = 0, rejected = 0;
    try (DirectoryStream<Path> files = Files.newDirectoryStream(Paths.get(args[1]), "*.bin")) {
      for (Path file : files) {
        String name = file.getFileName().toString();
        TextAssetDecoder.DecodeResult result = decodeFile(file, decoder,
            new TextAssetDecoder.DecodeContext(packageName, profile.getProperty("asset." + name, name), profileRef));
        if (result.isDecoded()) {
          Files.write(output.resolve(name + ".txt"), result.text().getBytes(StandardCharsets.UTF_8),
              StandardOpenOption.CREATE_NEW);
          decoded++;
        } else {
          Files.write(output.resolve(name + ".error"), result.reason().getBytes(StandardCharsets.UTF_8),
              StandardOpenOption.CREATE_NEW);
          rejected++;
        }
      }
    }
    System.out.println("decoded=" + decoded + " rejected=" + rejected);
    if (decoded + rejected == 0 || rejected > 0) System.exit(2);
  }

  private static TextAssetDecoder.DecodeResult decodeFile(Path file, TextAssetDecoder decoder,
      TextAssetDecoder.DecodeContext context) throws IOException {
    if (Files.size(file) > 16 * 1024 * 1024) {
      return TextAssetDecoder.DecodeResult.rejected("payload-too-large");
    }
    return decoder.decode(Files.readAllBytes(file), context);
  }


  private static byte[] hex(String value) {
    if (value == null || !value.matches("[0-9a-fA-F]+") || (value.length() & 1) != 0) {
      throw new IllegalArgumentException("无效的十六进制参数");
    }
    byte[] result = new byte[value.length() / 2];
    for (int i = 0; i < result.length; i++) result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
    return result;
  }
}
