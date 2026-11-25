export class AcmoConfig {
  public static API_VERSION = '4.0';
  public static BASE_URL = `https://api.tyrads.com/v${this.API_VERSION}/`;
  public static STAGING_BASE_URL = `https://api.stage.tyrads.com/v${this.API_VERSION}/`;
  public static WEB_URL = 'v4.sdk.tyrads.com';
  public static STAGING_WEB_URL =
    'staging.tyr-sdk-webapp-monorepo-v4.pages.dev';
  public static MAJOR_VERSION = '4';
  public static MINOR_VERSION = '0';
  public static PATCH_VERSION = '1';
  public static BUILD_VERSION = '3';
  public static SDK_PLATFORM = 'React Native';
  public static SDK_VERSION = `${this.MAJOR_VERSION}.${this.MINOR_VERSION}.${this.PATCH_VERSION}-${this.BUILD_VERSION}`;
}
